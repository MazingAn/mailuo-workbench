package mailuo.workbench.business.projects.adapter.out.mongo;

import static com.mongodb.client.model.Filters.*;
import static com.mongodb.client.model.Indexes.ascending;

import com.mongodb.*;
import com.mongodb.client.*;
import com.mongodb.client.model.IndexOptions;
import java.util.*;
import mailuo.workbench.business.projects.port.out.GovernanceJournal;
import mailuo.workbench.platform.directory.api.DirectoryReferenceGuard;
import org.bson.Document;
import org.bson.conversions.Bson;
import tools.jackson.databind.json.JsonMapper;

public final class MongoGovernanceJournal implements GovernanceJournal, DirectoryReferenceGuard {
  private final MongoCollection<Document> rows;
  private final JsonMapper json;
  public MongoGovernanceJournal(MongoDatabase db, JsonMapper json) {
    this.json = json;
    rows = db.getCollection("project_governance_revisions").withReadPreference(ReadPreference.primary()).withWriteConcern(WriteConcern.MAJORITY);
    rows.createIndex(ascending("itemId", "version"), new IndexOptions().unique(true));
    rows.createIndex(ascending("itemId", "requestId"), new IndexOptions().unique(true));
    rows.createIndex(ascending("projectId", "itemId", "version"));
    rows.createIndex(ascending("people"));
    rows.createIndex(ascending("people.0", "projectId"));
  }

  private List<Revision> read(Bson filter) {
    return rows.find(filter).sort(ascending("itemId", "version")).projection(new Document("data", 1))
        .map(row -> json.readValue(row.getString("data"), Revision.class)).into(new ArrayList<>());
  }
  public List<Revision> list(String projectId) { return read(eq("projectId", projectId)); }
  public List<Revision> history(String projectId, String itemId) {
    return read(and(eq("projectId", projectId), eq("itemId", itemId)));
  }
  public List<String> ownerProjectsAfter(String employeeId, String after, int limit) {
    // Every immutable revision stores its owner first. Current ownership is verified against the latest revision.
    var filter = and(eq("people.0", employeeId), gt("projectId", after));
    return rows.aggregate(List.of(com.mongodb.client.model.Aggregates.match(filter),
        com.mongodb.client.model.Aggregates.group("$projectId"), com.mongodb.client.model.Aggregates.sort(ascending("_id")),
        com.mongodb.client.model.Aggregates.limit(limit))).map(row -> row.getString("_id")).into(new ArrayList<>());
  }
  public boolean append(Revision revision) {
    var row = new Document("itemId", revision.itemId()).append("version", revision.version())
        .append("projectId", revision.projectId()).append("requestId", revision.edit().requestId())
        .append("people", List.of(revision.edit().ownerId(), revision.actorId())).append("data", json.writeValueAsString(revision));
    try { rows.insertOne(row); return true; }
    catch (MongoWriteException failure) {
      if (failure.getError().getCategory() == ErrorCategory.DUPLICATE_KEY) return false;
      throw failure;
    }
  }

  public void checkPersonDeletion(String id) {
    if (rows.find(eq("people", id)).projection(new Document("_id", 1)).first() != null)
      throw new IllegalStateException("该人员仍被项目治理办理记录引用");
  }
  public void checkOrganizationDeletion(String id) {}
}
