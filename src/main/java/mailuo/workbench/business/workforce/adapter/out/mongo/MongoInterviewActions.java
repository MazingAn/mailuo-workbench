package mailuo.workbench.business.workforce.adapter.out.mongo;

import static com.mongodb.client.model.Filters.eq;
import static com.mongodb.client.model.Filters.and;
import static com.mongodb.client.model.Filters.in;
import static com.mongodb.client.model.Filters.ne;
import static com.mongodb.client.model.Aggregates.match;
import static com.mongodb.client.model.Aggregates.project;
import static com.mongodb.client.model.Aggregates.unwind;
import static com.mongodb.client.model.Updates.set;

import com.mongodb.ErrorCategory;
import com.mongodb.MongoWriteException;
import com.mongodb.ReadPreference;
import com.mongodb.WriteConcern;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Indexes;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import mailuo.workbench.business.workforce.port.out.InterviewActionStore;
import org.bson.Document;

public final class MongoInterviewActions implements InterviewActionStore {
  private final MongoCollection<Document> records;

  public MongoInterviewActions(MongoDatabase database) {
    records = database.getCollection("crm_interview_actions")
        .withReadPreference(ReadPreference.primary()).withWriteConcern(WriteConcern.MAJORITY);
    records.createIndex(Indexes.ascending("taskId"));
    records.createIndex(Indexes.ascending("interviewId", "customerId", "_id.employee"));
  }

  private static Document key(String employee, String request) {
    return new Document("employee", employee).append("request", request);
  }

  @Override public List<InterviewTask> confirmedForTasks(Set<String> taskIds) {
    if (taskIds.isEmpty()) return List.of();
    var lookup = new Document("from", "market_follow_ups").append("localField", "interviewId")
        .append("foreignField", "_id").append("as", "interview")
        .append("pipeline", List.of(new Document("$project", new Document("customerId", 1).append("subject", 1)
            .append("recordedBy", 1).append("requestId", 1))));
    var matchesReceipt = new Document("$expr", new Document("$and", List.of(
        new Document("$eq", List.of("$interview.customerId", "$customerId")),
        new Document("$eq", List.of("$interview.requestId", "$interviewRequest")),
        new Document("$eq", List.of("$interview.recordedBy", "$_id.employee")))));
    return records.aggregate(List.of(match(and(in("taskId", taskIds), ne("interviewId", null))),
        new Document("$lookup", lookup), unwind("$interview"), match(matchesReceipt),
        project(new Document("_id", 0).append("taskId", 1).append("customerId", 1)
            .append("interviewId", 1).append("subject", "$interview.subject"))))
        .map(row -> new InterviewTask(row.getString("taskId"), row.getString("customerId"),
            row.getString("interviewId"), row.getString("subject"))).into(new ArrayList<>());
  }

  @Override public Optional<Plan> find(String employee, String request) {
    return Optional.ofNullable(records.find(eq("_id", key(employee, request))).first()).map(MongoInterviewActions::plan);
  }

  @Override public Optional<Plan> confirmedInterview(String employee, String customerId, String interviewId) {
    return Optional.ofNullable(records.find(and(eq("interviewId", interviewId), eq("customerId", customerId),
        eq("_id.employee", employee))).first()).map(MongoInterviewActions::plan);
  }

  private static Plan plan(Document r) {
    return new Plan(r.getString("signature"), r.getString("customerId"), r.getString("companyId"),
            r.getString("contactId"), r.getBoolean("newContact"), r.getString("contactOrg"),
            r.getString("taskId"), r.getString("taskOrg"), r.getString("interviewRequest"), r.getString("interviewId"));
  }

  @Override public Plan reserve(String employee, String request, Plan p) {
    var doc = new Document("_id", key(employee, request)).append("signature", p.signature())
        .append("customerId", p.customerId()).append("companyId", p.companyId())
        .append("contactId", p.contactId()).append("newContact", p.newContact()).append("contactOrg", p.contactOrg())
        .append("taskId", p.taskId()).append("taskOrg", p.taskOrg()).append("interviewRequest", p.interviewRequest());
    try {
      records.insertOne(doc);
      return p;
    } catch (MongoWriteException duplicate) {
      if (duplicate.getError().getCategory() != ErrorCategory.DUPLICATE_KEY) throw duplicate;
      return find(employee, request).orElseThrow();
    }
  }

  @Override public void finish(String employee, String request, String interviewId) {
    if (records.updateOne(eq("_id", key(employee, request)), set("interviewId", interviewId)).getMatchedCount() != 1)
      throw new IllegalStateException("未找到本次访谈的确认请求");
  }
}
