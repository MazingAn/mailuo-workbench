package mailuo.workbench.business.projects.adapter.out.mongo;

import static com.mongodb.client.model.Filters.*;
import com.mongodb.ReadPreference;
import com.mongodb.WriteConcern;
import com.mongodb.MongoWriteException;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.IndexOptions;
import java.util.List;
import java.util.Optional;
import mailuo.workbench.business.projects.api.ProjectFile.Project;
import mailuo.workbench.business.projects.port.out.ProjectStore;
import mailuo.workbench.platform.directory.api.DirectoryReferenceGuard;
import org.bson.Document;
import tools.jackson.databind.json.JsonMapper;

public final class MongoProjects implements ProjectStore, DirectoryReferenceGuard {
  private final MongoCollection<Document> projects;
  private final JsonMapper json;
  public MongoProjects(MongoDatabase database, JsonMapper json) {
    this.json = json;
    projects = database.getCollection("projects").withReadPreference(ReadPreference.primary()).withWriteConcern(WriteConcern.MAJORITY);
    projects.createIndex(Indexes.compoundIndex(Indexes.ascending("organizationId"), Indexes.descending("updatedAt", "_id")));
    projects.createIndex(Indexes.ascending("ownerId", "_id"));
    projects.createIndex(Indexes.ascending("customerId"));
    projects.createIndex(Indexes.ascending("contractIds"));
    projects.createIndex(Indexes.ascending("nameKey", "_id"));
    projects.createIndex(Indexes.ascending("conversationActions.key"), new IndexOptions().unique(true).sparse(true));
    // Existing JSON records remain authoritative; only rebuild missing search projections.
    for (var row : projects.find(or(exists("contractIds", false), exists("nameKey", false)))) {
      var project = read(row);
      projects.updateOne(and(eq("_id", project.id()), eq("version", project.version())),
          new Document("$set", new Document("customerId", project.information().customerId())
              .append("nameKey", project.information().name().toLowerCase(java.util.Locale.ROOT))
              .append("contractIds", project.contracts().stream().map(link -> link.contractId()).toList())));
    }
  }
  private Document document(Project p) {
    return new Document("_id", p.id()).append("version", p.version())
        .append("nameKey", p.information().name().toLowerCase(java.util.Locale.ROOT))
        .append("organizationId", p.information().organizationId()).append("ownerId", p.information().ownerId())
        .append("customerId", p.information().customerId())
        .append("contractIds", p.contracts().stream().map(link -> link.contractId()).toList())
        .append("createdBy", p.createdBy()).append("updatedAt", java.util.Date.from(p.updatedAt()))
        .append("data", json.writeValueAsString(p));
  }
  private Project read(Document row) { return json.readValue(row.getString("data"), Project.class); }
  public Optional<Project> find(String id) { return Optional.ofNullable(projects.find(eq("_id", id)).first()).map(this::read); }
  public boolean insert(Project project) {
    try { projects.insertOne(document(project)); return true; }
    catch (MongoWriteException failure) { if (failure.getError().getCode() == 11000) return false; throw failure; }
  }
  public boolean replace(Project project, long expected) {
    return projects.updateOne(and(eq("_id", project.id()), eq("version", expected)), projectUpdate(project)).getMatchedCount() == 1;
  }
  // Conversation receipts belong to their original confirmations and survive ordinary project edits.
  private Document projectUpdate(Project project) {
    var data = document(project);
    data.remove("_id");
    return new Document("$set", data);
  }
  @Override public List<Project> potentialForContract(String customerId, String contractId, String afterId, int limit) {
    var scope = or(eq("customerId", customerId), eq("customerId", null), eq("contractIds", contractId));
    return projects.find(and(scope, gt("_id", afterId))).sort(Indexes.ascending("_id"))
        .limit(limit).map(this::read).into(new java.util.ArrayList<>());
  }
  @Override public Optional<Applied> confirmation(String key) {
    var row = projects.find(eq("conversationActions.key", key))
        .projection(new Document("data", 1).append("conversationActions", new Document("$elemMatch", new Document("key", key))))
        .first();
    if (row == null) return Optional.empty();
    var action = row.getList("conversationActions", Document.class).getFirst();
    return Optional.of(new Applied(read(row), json.readValue(action.getString("data"), Confirmation.class)));
  }
  @Override public boolean saveConfirmed(Project project, long expectedVersion, Confirmation confirmation) {
    var action = new Document("key", confirmation.key()).append("data", json.writeValueAsString(confirmation));
    try {
      if (expectedVersion == 0) {
        projects.insertOne(document(project).append("conversationActions", List.of(action)));
        return true;
      }
      return projects.updateOne(and(eq("_id", project.id()), eq("version", expectedVersion),
              ne("conversationActions.key", confirmation.key())),
          projectUpdate(project).append("$push", new Document("conversationActions", action))).getMatchedCount() == 1;
    } catch (MongoWriteException failure) {
      if (failure.getError().getCode() == 11000) return false;
      throw failure;
    }
  }
  public List<Project> page(String organizationId, int offset, int limit) {
    return projects.find(organizationId == null ? new Document() : eq("organizationId", organizationId))
        .sort(Indexes.descending("updatedAt", "_id")).skip(offset).limit(limit).map(this::read).into(new java.util.ArrayList<>());
  }
  public List<Project> related(String customerId, String contractId, int offset, int limit) {
    if (customerId == null && contractId == null) return List.of();
    var filters = new java.util.ArrayList<org.bson.conversions.Bson>();
    if (customerId != null) filters.add(eq("customerId", customerId));
    if (contractId != null) filters.add(eq("contractIds", contractId));
    return projects.find(and(filters)).sort(Indexes.descending("updatedAt", "_id"))
        .skip(offset).limit(limit).map(this::read).into(new java.util.ArrayList<>());
  }

  @Override public List<Project> namedAfter(List<String> names, String after, int limit) {
    var keys = names.stream().map(name -> name.toLowerCase(java.util.Locale.ROOT)).toList();
    return projects.find(and(in("nameKey", keys), gt("_id", after))).sort(Indexes.ascending("_id"))
        .limit(limit).map(this::read).into(new java.util.ArrayList<>());
  }
  @Override public List<Project> ownedAfter(String ownerId, String after, int limit) {
    return projects.find(and(eq("ownerId", ownerId), gt("_id", after))).sort(Indexes.ascending("_id"))
        .limit(limit).map(this::read).into(new java.util.ArrayList<>());
  }
  @Override public List<Project> findAll(List<String> ids) {
    return projects.find(in("_id", ids)).sort(Indexes.ascending("_id")).map(this::read).into(new java.util.ArrayList<>());
  }
  @Override public void checkPersonDeletion(String id) {
    if (projects.countDocuments(or(eq("ownerId", id), eq("createdBy", id))) > 0)
      throw new IllegalStateException("人员仍被项目档案引用");
  }
  @Override public void checkOrganizationDeletion(String id) {
    if (projects.countDocuments(eq("organizationId", id)) > 0) throw new IllegalStateException("部门仍被项目档案引用");
  }
}
