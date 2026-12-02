package mailuo.workbench.platform.approval.adapter.out.mongo;

import static com.mongodb.client.model.Filters.*;
import static com.mongodb.client.model.Indexes.ascending;
import static com.mongodb.client.model.Updates.*;
import com.mongodb.ErrorCategory;
import com.mongodb.MongoWriteException;
import com.mongodb.ReadPreference;
import com.mongodb.WriteConcern;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.FindOneAndUpdateOptions;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.ReturnDocument;
import com.mongodb.client.model.Sorts;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import mailuo.workbench.platform.approval.api.Approvals.Request;
import mailuo.workbench.platform.approval.api.Approvals.Status;
import mailuo.workbench.platform.approval.api.ResourceReviews;
import mailuo.workbench.platform.approval.api.WorkItem;
import mailuo.workbench.platform.approval.port.out.ApprovalStore;
import mailuo.workbench.platform.directory.api.DirectoryReferenceGuard;
import org.bson.Document;
import org.bson.conversions.Bson;
import tools.jackson.databind.json.JsonMapper;

public final class MongoApprovalStore implements ApprovalStore, DirectoryReferenceGuard {
  private final MongoCollection<Document> requests;
  private final JsonMapper json;

  public MongoApprovalStore(MongoDatabase database, JsonMapper json) {
    requests = database.getCollection("approval_requests").withReadPreference(ReadPreference.primary())
        .withWriteConcern(WriteConcern.MAJORITY);
    this.json = json;
  }

  public void initializeIndexes() {
    requests.createIndex(ascending("submittedBy", "sopId", "sopVersion", "requestKey"), new IndexOptions().unique(true));
    requests.createIndex(ascending("submittedBy", "createdAt", "_id"));
    requests.createIndex(ascending("status", "organizationId", "createdAt", "_id"));
    requests.createIndex(ascending("decidedBy"));
  }

  @Override public Request insertOrGet(Request candidate) {
    var entry = new Document("_id", candidate.id()).append("sopId", candidate.sopId()).append("sopVersion", candidate.sopVersion())
        .append("stepIndex", candidate.stepIndex()).append("unitId", candidate.unitId()).append("unitVersion", candidate.unitVersion())
        .append("submittedBy", candidate.submittedBy()).append("organizationId", candidate.organizationId())
        .append("createdAt", Date.from(candidate.createdAt())).append("status", candidate.status().name())
        .append("requestKey", candidate.item().requestKey()).append("item", workItem(candidate.item()));
    try {
      requests.insertOne(entry);
      return candidate;
    } catch (MongoWriteException failure) {
      if (failure.getError().getCategory() != ErrorCategory.DUPLICATE_KEY) throw failure;
      return submission(candidate.submittedBy(), candidate.sopId(), candidate.sopVersion(), candidate.item().requestKey())
          .orElseThrow(() -> failure);
    }
  }

  @Override public Optional<Request> find(String id) {
    return Optional.ofNullable(requests.find(eq("_id", id)).first()).map(this::decode);
  }
  @Override public Optional<Request> submission(String employeeId, String sopId, int version, String requestKey) {
    return Optional.ofNullable(requests.find(and(eq("submittedBy", employeeId), eq("sopId", sopId),
        eq("sopVersion", version), eq("requestKey", requestKey))).first()).map(this::decode);
  }

  @Override public List<Request> bySubmitter(String employeeId, int offset, int limit) {
    return page(and(eq("submittedBy", employeeId), ne("sopId", ResourceReviews.PROCESS)), offset, limit);
  }

  @Override public List<Request> pending(Set<String> organizations, boolean all, String excludeSubmitter, int offset, int limit) {
    var filters = new ArrayList<Bson>();
    filters.add(eq("status", Status.PENDING.name()));
    filters.add(ne("sopId", ResourceReviews.PROCESS));
    filters.add(ne("submittedBy", excludeSubmitter));
    if (!all) filters.add(in("organizationId", organizations));
    return page(and(filters), offset, limit);
  }

  private List<Request> page(Bson filter, int offset, int limit) {
    return requests.find(filter).sort(Sorts.descending("createdAt", "_id")).skip(offset).limit(limit)
        .map(this::decode).into(new ArrayList<>());
  }

  @Override public Request finishIfPending(String id, Status status, String reviewer, Instant at, String reason, Object result) {
    String resultJson = result == null ? null : json.writeValueAsString(result);
    var updated = requests.findOneAndUpdate(and(eq("_id", id), eq("status", Status.PENDING.name())),
        combine(set("status", status.name()), set("decidedBy", reviewer), set("decidedAt", Date.from(at)),
            set("reason", reason), set("resultJson", resultJson)), new FindOneAndUpdateOptions().returnDocument(ReturnDocument.AFTER));
    return updated == null ? find(id).orElseThrow(() -> new IllegalStateException("审批记录已不存在")) : decode(updated);
  }

  @Override public void checkPersonDeletion(String personId) {
    if (requests.find(or(eq("submittedBy", personId), eq("decidedBy", personId))).projection(new Document("_id", 1)).first() != null)
      throw new IllegalStateException("员工已关联审批记录");
  }
  @Override public void checkOrganizationDeletion(String organizationId) {
    if (requests.find(eq("organizationId", organizationId)).projection(new Document("_id", 1)).first() != null)
      throw new IllegalStateException("部门已关联审批记录");
  }

  private static Document workItem(WorkItem item) {
    var refs = item.attachments().stream().map(ref -> new Document("domain", ref.domain()).append("id", ref.id())
        .append("version", ref.version())).toList();
    return new Document("title", item.title()).append("goal", item.goal()).append("annotation", item.annotation())
        .append("attachments", refs).append("nextAgent", item.nextAgent()).append("prompt", item.prompt());
  }

  private Request decode(Document doc) {
    var data = doc.get("item", Document.class);
    var refs = data.getList("attachments", Document.class).stream().map(ref -> new WorkItem.ResourceRef(
        ref.getString("domain"), ref.getString("id"), ref.getLong("version"))).toList();
    var item = new WorkItem(doc.getString("requestKey"), data.getString("title"), data.getString("goal"),
        data.getString("annotation"), refs, data.getString("nextAgent"), data.getString("prompt"));
    var decided = doc.getDate("decidedAt");
    String result = doc.getString("resultJson");
    return new Request(doc.getString("_id"), doc.getString("sopId"), doc.getInteger("sopVersion"), doc.getInteger("stepIndex"),
        doc.getString("unitId"), doc.getInteger("unitVersion"), doc.getString("submittedBy"), doc.getString("organizationId"),
        doc.getDate("createdAt").toInstant(), item, Status.valueOf(doc.getString("status")), doc.getString("decidedBy"),
        decided == null ? null : decided.toInstant(), doc.getString("reason"), result == null ? null : json.readTree(result));
  }
}
