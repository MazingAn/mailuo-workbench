package mailuo.workbench.business.projects.adapter.out.mongo;
import static com.mongodb.client.model.Filters.*;
import com.mongodb.client.*;
import com.mongodb.*;
import java.util.*;
import mailuo.workbench.business.projects.api.ProjectExecution.Plan;
import mailuo.workbench.business.projects.port.out.ProjectExecutionStore;
import mailuo.workbench.platform.directory.api.DirectoryReferenceGuard;
import org.bson.Document;
import tools.jackson.databind.json.JsonMapper;
public final class MongoProjectExecution implements ProjectExecutionStore,DirectoryReferenceGuard {
  private final MongoCollection<Document> rows;private final JsonMapper json;
  public MongoProjectExecution(MongoDatabase db,JsonMapper json){
    this.json=json;
    rows=db.getCollection("project_execution").withReadPreference(ReadPreference.primary()).withWriteConcern(WriteConcern.MAJORITY);
    rows.createIndex(com.mongodb.client.model.Indexes.ascending("people", "_id"));
  }
  public List<String> assignedAfter(String employeeId, String after, int limit) {
    return rows.find(and(eq("people", employeeId), gt("_id", after))).sort(new Document("_id", 1))
        .projection(new Document("_id", 1)).limit(limit).map(row -> row.getString("_id")).into(new ArrayList<>());
  }
  public Optional<Plan> find(String id){return Optional.ofNullable(rows.find(eq("_id",id)).first()).map(row->json.readValue(row.getString("data"),Plan.class));}
  public java.util.stream.Stream<Plan> savedPlans() {
    var cursor = rows.find().projection(new Document("data", 1)).sort(new Document("_id", 1)).batchSize(100)
        .map(row -> json.readValue(row.getString("data"), Plan.class)).iterator();
    return java.util.stream.StreamSupport.stream(Spliterators.spliteratorUnknownSize(cursor, Spliterator.ORDERED), false)
        .onClose(cursor::close);
  }
  public Map<String, Plan> findAll(List<String> ids) {
    var plans = new HashMap<String, Plan>();
    if (!ids.isEmpty()) {
      for (var row : rows.find(in("_id", ids))) {
        var plan = json.readValue(row.getString("data"), Plan.class);
        plans.put(plan.projectId(), plan);
      }
    }
    return plans;
  }
  public Optional<ConfirmedNote> note(String projectId, String requestId) {
    var row = rows.find(eq("_id", projectId)).projection(new Document("notes." + requestId, 1)).first();
    if (row == null || row.get("notes", Document.class) == null) return Optional.empty();
    return Optional.ofNullable(row.get("notes", Document.class).getString(requestId))
        .map(value -> json.readValue(value, ConfirmedNote.class));
  }
  public boolean save(Plan plan, long expected) {
    return persist(plan, expected, null);
  }
  public boolean saveWithNote(Plan plan, long expected, ConfirmedNote confirmation) {
    return persist(plan, expected, Objects.requireNonNull(confirmation));
  }
  private boolean persist(Plan plan, long expected, ConfirmedNote confirmation) {
    var fields = new Document("version", plan.version())
        .append("people", plan.steps().stream().map(s -> s.ownerId()).distinct().toList())
        .append("updatedBy", plan.updatedBy()).append("data", json.writeValueAsString(plan));
    if (expected > 0) {
      var filter = and(eq("_id", plan.projectId()), eq("version", expected));
      if (confirmation != null) {
        String key = "notes." + confirmation.receipt().requestId();
        filter = and(filter, exists(key, false));
        fields.append(key, json.writeValueAsString(confirmation));
      }
      return rows.updateOne(filter, new Document("$set", fields)).getMatchedCount() == 1;
    }
    fields.append("_id", plan.projectId());
    if (confirmation != null) fields.append("notes", new Document(confirmation.receipt().requestId(), json.writeValueAsString(confirmation)));
    try {
      rows.insertOne(fields);
      return true;
    } catch (MongoWriteException duplicate) {
      if (duplicate.getError().getCode() == 11000) return false;
      throw duplicate;
    }
  }
  public void checkPersonDeletion(String id){if(rows.countDocuments(or(eq("people",id),eq("updatedBy",id)))>0)throw new IllegalStateException("人员仍被项目执行记录引用");}
  public void checkOrganizationDeletion(String id){}
}
