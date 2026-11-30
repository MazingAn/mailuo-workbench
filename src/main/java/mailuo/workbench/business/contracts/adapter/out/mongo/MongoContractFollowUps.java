package mailuo.workbench.business.contracts.adapter.out.mongo;

import static com.mongodb.client.model.Filters.*;
import static com.mongodb.client.model.Indexes.ascending;
import static com.mongodb.client.model.Updates.*;

import com.mongodb.ErrorCategory;
import com.mongodb.MongoWriteException;
import com.mongodb.ReadPreference;
import com.mongodb.WriteConcern;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.UpdateOptions;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Date;
import mailuo.workbench.business.contracts.api.ContractFile.State;
import mailuo.workbench.business.contracts.api.ContractFollowUp.Actual;
import mailuo.workbench.business.contracts.api.ContractFollowUp.Planned;
import mailuo.workbench.business.contracts.port.out.ContractFollowUpStore;
import org.bson.Document;

public final class MongoContractFollowUps implements ContractFollowUpStore {
  private final MongoContractRegister register;
  private final MongoCollection<Document> actuals;
  private final MongoCollection<Document> links;

  public MongoContractFollowUps(MongoDatabase db, MongoContractRegister register) {
    this.register = register;
    this.actuals = db.getCollection("contract_follow_up_actuals")
        .withReadPreference(ReadPreference.primary()).withWriteConcern(WriteConcern.MAJORITY);
    this.links = db.getCollection("contract_follow_up_tasks");
    this.actuals.createIndex(ascending("contractId"));
    this.links.createIndex(ascending("contractId"));
    this.links.createIndex(ascending("taskId"));
  }

  @Override public List<State> activeAfter(String cursor, int limit) {
    return register.activeFollowUps(cursor, limit);
  }

  @Override public List<String> pendingRemovalAfter(String cursor, int limit) {
    return register.pendingRemovalAfter(cursor, limit);
  }

  @Override public boolean isDeleted(String contractId) { return register.isDeleted(contractId); }

  @Override public void finishRemoval(String contractId) { register.finishRemoval(contractId); }

  @Override public Map<String, NodeDates> dates(String contractId) {
    var result = new HashMap<String, NodeDates>();
    for (var row : actuals.find(eq("contractId", contractId)).projection(new Document("history", 0))) {
      var actual = row.containsKey("actualOn") ? new Actual(row.getString("actualOn"), row.getString("evidence")) : null;
      var plan = row.containsKey("plannedOn") ? new Planned(row.getString("plannedOn"), row.getString("planEvidence")) : null;
      result.put(row.getString("nodeId"), new NodeDates(actual, plan, row.get("version", 0L)));
    }
    return result;
  }

  @Override public boolean recordPlan(String contractId, String nodeId, Planned planned, String employee, Instant at,
      long observedVersion, boolean actionable) {
    return record(contractId, nodeId, new DateWrite("plannedOn", "planEvidence", planned.plannedOn(), planned.evidence(),
        employee, planned.requestId(), planned.expectedVersion()), at, observedVersion, actionable);
  }

  @Override public boolean recordActual(String contractId, String nodeId, Actual actual, String employee, Instant at,
      long observedVersion) {
    return record(contractId, nodeId, new DateWrite("actualOn", "evidence", actual.actualOn(), actual.evidence(),
        employee, actual.requestId(), actual.expectedVersion()), at, observedVersion, true);
  }

  private record DateWrite(String field, String evidenceField, String date, String evidence, String employee,
                           String requestId, Long expectedVersion) {
    boolean replay(Document row) {
      if (row == null) return false;
      for (var event : row.getList("history", Document.class, List.of()).reversed()) {
        if (requestId != null && !requestId.equals(event.getString("requestId"))) continue;
        if (requestId == null && !event.containsKey(field)) continue;
        boolean same = date.equals(event.getString(field)) && evidence.equals(event.getString("evidence"))
            && employee.equals(event.getString("employeeId"));
        if (requestId == null) return same && (expectedVersion == null || expectedVersion.equals(row.get("version", 0L))
            || Long.valueOf(expectedVersion + 1).equals(event.getLong("version")));
        if (!same || !Objects.equals(expectedVersion, event.getLong("expectedVersion")))
          throw new IllegalStateException("该请求标识已用于另一项合同节点登记");
        return true;
      }
      return false;
    }
  }

  private boolean record(String contractId, String nodeId, DateWrite write, Instant at, long observedVersion,
      boolean actionable) {
    var id = eq("_id", key(contractId, nodeId));
    var current = actuals.find(id).first();
    if (write.replay(current)) return false;
    if (!actionable) throw new IllegalStateException("当前合同节点已无法调整计划日期");
    var expected = write.expectedVersion() == null ? observedVersion : write.expectedVersion();
    if (expected != observedVersion || expected != (current == null ? 0L : current.get("version", 0L)))
      throw changed();
    long next = expected + 1;
    var event = new Document(write.field(), write.date()).append("evidence", write.evidence())
        .append("employeeId", write.employee()).append("recordedAt", Date.from(at)).append("version", next)
        .append("requestId", write.requestId()).append("expectedVersion", write.expectedVersion());
    var version = expected == 0 ? or(exists("version", false), eq("version", 0L)) : eq("version", expected);
    try {
      var updated = actuals.updateOne(and(id, version), combine(setOnInsert("contractId", contractId),
          setOnInsert("nodeId", nodeId), set(write.field(), write.date()), set(write.evidenceField(), write.evidence()),
          set("version", next), push("history", event)), new UpdateOptions().upsert(current == null));
      if (updated.getMatchedCount() == 1 || updated.getUpsertedId() != null) return true;
    } catch (MongoWriteException collision) {
      if (collision.getError().getCategory() != ErrorCategory.DUPLICATE_KEY) throw collision;
    }
    if (write.replay(actuals.find(id).first())) return false;
    throw changed();
  }

  private static IllegalStateException changed() {
    return new IllegalStateException("合同节点已改变，请刷新后核对日期和依据");
  }

  @Override public Map<String, TaskLink> tasks(String contractId) {
    var result = new HashMap<String, TaskLink>();
    for (var row : links.find(eq("contractId", contractId)))
      result.put(row.getString("nodeId"), new TaskLink(row.getString("taskId"), row.getString("period")));
    return result;
  }

  @Override public void linkTask(String contractId, String nodeId, TaskLink link) {
    links.updateOne(eq("_id", key(contractId, nodeId)), combine(setOnInsert("contractId", contractId),
        setOnInsert("nodeId", nodeId), set("taskId", link.taskId()), set("period", link.period())), new UpdateOptions().upsert(true));
    register.resumeRemoval(contractId);
  }

  @Override public java.util.Optional<String> contractForTask(String taskId) {
    var row = links.find(eq("taskId", taskId)).first();
    return row == null ? java.util.Optional.empty() : java.util.Optional.of(row.getString("contractId"));
  }

  @Override public List<TaskNode> taskNodes(java.util.Set<String> taskIds) {
    return links.find(in("taskId", taskIds)).projection(new Document("contractId", 1).append("nodeId", 1).append("taskId", 1))
        .map(row -> new TaskNode(row.getString("taskId"), row.getString("contractId"), row.getString("nodeId")))
        .into(new java.util.ArrayList<>());
  }

  private static String key(String contractId, String nodeId) { return contractId + ":" + nodeId; }
}
