package mailuo.workbench.business.contracts.adapter.out.mongo;

import static com.mongodb.client.model.Filters.*;
import static com.mongodb.client.model.Indexes.ascending;
import static com.mongodb.client.model.Updates.*;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.UpdateOptions;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
    this.actuals = db.getCollection("contract_follow_up_actuals");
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

  @Override public Map<String, Actual> actuals(String contractId) {
    var result = new HashMap<String, Actual>();
    for (var row : actuals.find(and(eq("contractId", contractId), exists("actualOn"))))
      result.put(row.getString("nodeId"), new Actual(row.getString("actualOn"), row.getString("evidence")));
    return result;
  }

  @Override public Map<String, Planned> planned(String contractId) {
    var result = new HashMap<String, Planned>();
    for (var row : actuals.find(and(eq("contractId", contractId), exists("plannedOn"))))
      result.put(row.getString("nodeId"), new Planned(row.getString("plannedOn"), row.getString("planEvidence")));
    return result;
  }

  @Override public void recordPlan(String contractId, String nodeId, Planned planned, String employee, Instant at) {
    var evidence = new Document("plannedOn", planned.plannedOn()).append("evidence", planned.evidence())
        .append("employeeId", employee).append("recordedAt", Date.from(at));
    actuals.updateOne(eq("_id", key(contractId, nodeId)), combine(setOnInsert("contractId", contractId),
        setOnInsert("nodeId", nodeId), set("plannedOn", planned.plannedOn()), set("planEvidence", planned.evidence()),
        push("history", evidence)), new UpdateOptions().upsert(true));
  }

  @Override public void recordActual(String contractId, String nodeId, Actual actual, String employee, Instant at) {
    var evidence = new Document("actualOn", actual.actualOn()).append("evidence", actual.evidence())
        .append("employeeId", employee).append("recordedAt", Date.from(at));
    actuals.updateOne(eq("_id", key(contractId, nodeId)), combine(setOnInsert("contractId", contractId),
        setOnInsert("nodeId", nodeId), set("actualOn", actual.actualOn()), set("evidence", actual.evidence()),
        push("history", evidence)), new UpdateOptions().upsert(true));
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
