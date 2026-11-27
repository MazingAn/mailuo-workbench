package mailuo.workbench.platform.workflow.adapter.out.mongo;

import static com.mongodb.client.model.Filters.*;
import static com.mongodb.client.model.Indexes.ascending;
import static com.mongodb.client.model.Updates.*;

import com.mongodb.ErrorCategory;
import com.mongodb.MongoWriteException;
import com.mongodb.ReadConcern;
import com.mongodb.ReadPreference;
import com.mongodb.WriteConcern;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.FindOneAndUpdateOptions;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.ReturnDocument;
import java.time.Clock;
import java.util.Date;
import java.util.List;
import mailuo.workbench.platform.workflow.port.out.WorkflowRunStore;
import org.bson.Document;
import org.bson.conversions.Bson;

public final class MongoWorkflowRunStore implements WorkflowRunStore {
  private final MongoCollection<Document> runs;
  private final Clock clock;

  public MongoWorkflowRunStore(MongoDatabase database, Clock clock) {
    this.runs = database.getCollection("workflow_runs").withReadPreference(ReadPreference.primary())
        .withReadConcern(ReadConcern.MAJORITY).withWriteConcern(WriteConcern.MAJORITY);
    this.clock = clock;
  }

  public void initializeIndexes() {
    runs.createIndex(ascending("approvalId"), new IndexOptions().unique(true).sparse(true));
  }

  @Override public State open(Start start) {
    var now = Date.from(clock.instant());
    var initial = new Document("employeeId", start.employeeId()).append("sopId", start.sopId())
        .append("sopVersion", start.sopVersion()).append("requestFingerprint", start.requestFingerprint())
        .append("planFingerprint", start.planFingerprint()).append("stepCount", start.stepCount())
        .append("nextStep", 0).append("status", "RUNNING").append("createdAt", now).append("updatedAt", now);
    var saved = runs.findOneAndUpdate(eq("_id", start.runId()), new Document("$setOnInsert", initial),
        new FindOneAndUpdateOptions().upsert(true).returnDocument(ReturnDocument.AFTER));
    var original = new Start(saved.getString("_id"), saved.getString("employeeId"), saved.getString("sopId"),
        saved.getInteger("sopVersion"), saved.getString("requestFingerprint"), saved.getString("planFingerprint"),
        saved.getInteger("stepCount"));
    if (!start.employeeId().equals(original.employeeId()) || !start.sopId().equals(original.sopId())
        || start.sopVersion() != original.sopVersion() || start.stepCount() != original.stepCount()
        || !start.planFingerprint().equals(original.planFingerprint()))
      throw new IllegalStateException("运行身份或已固定的执行计划发生变化");
    if (!start.requestFingerprint().equals(original.requestFingerprint()))
      throw new InputConflict(saved.getInteger("nextStep") > 0);
    return state(saved);
  }

  @Override public State advance(String runId, int expectedNext, String status) {
    if (!"RUNNING".equals(status) && !"COMPLETED".equals(status))
      throw new IllegalArgumentException("工作流步骤推进状态无效");
    var saved = runs.findOneAndUpdate(activeStep(runId, expectedNext),
        combine(inc("nextStep", 1), set("status", status), set("updatedAt", Date.from(clock.instant()))),
        new FindOneAndUpdateOptions().returnDocument(ReturnDocument.AFTER));
    return state(saved == null ? current(runId) : saved);
  }

  @Override public void fail(String runId, int expectedNext) {
    runs.updateOne(and(eq("_id", runId), eq("nextStep", expectedNext), eq("status", "RUNNING")),
        combine(set("status", "FAILED"), set("updatedAt", Date.from(clock.instant()))));
  }

  @Override public void waiting(String runId, int expectedNext, String approvalId) {
    if (approvalId == null || approvalId.isBlank()) throw new IllegalArgumentException("缺少审批标识");
    try {
      var updated = runs.updateOne(activeStep(runId, expectedNext),
          combine(set("approvalId", approvalId), set("status", "WAITING"), set("updatedAt", Date.from(clock.instant()))));
      if (updated.getMatchedCount() == 0 && !approvalId.equals(current(runId).getString("approvalId")))
        throw new IllegalStateException("工作流运行无法关联当前审批");
    } catch (MongoWriteException failure) {
      if (failure.getError().getCategory() != ErrorCategory.DUPLICATE_KEY) throw failure;
      throw new IllegalStateException("审批已关联其他工作流运行", failure);
    }
  }

  @Override public void decided(String approvalId, boolean approved) {
    var fields = new Document("status", approved ? "COMPLETED" : "RETURNED")
        .append("updatedAt", Date.from(clock.instant()));
    if (approved) fields.append("nextStep", "$stepCount");
    runs.updateOne(and(eq("approvalId", approvalId), eq("status", "WAITING")), List.of(new Document("$set", fields)));
  }

  private static Bson activeStep(String runId, int expectedNext) {
    return and(eq("_id", runId), eq("nextStep", expectedNext), in("status", "RUNNING", "FAILED"));
  }

  private Document current(String runId) {
    var row = runs.find(eq("_id", runId)).first();
    if (row == null) throw new IllegalStateException("工作流运行不存在");
    return row;
  }

  private static State state(Document row) {
    return new State(row.getInteger("nextStep"), row.getString("status"));
  }
}
