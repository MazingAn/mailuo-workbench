package mailuo.workbench.business.projects.adapter.out.mongo;

import static com.mongodb.client.model.Filters.*;
import static com.mongodb.client.model.Indexes.*;
import com.mongodb.*;
import com.mongodb.client.*;
import java.util.Date;
import java.util.Optional;
import mailuo.workbench.business.projects.api.ProjectDesign;
import mailuo.workbench.business.projects.port.out.DesignDocuments;
import mailuo.workbench.platform.directory.api.DirectoryReferenceGuard;
import org.bson.Document;

public final class MongoDesignDocuments implements DesignDocuments, DirectoryReferenceGuard {
  private final MongoCollection<Document> docs, turns;

  public MongoDesignDocuments(MongoDatabase database) {
    turns = database.getCollection("project_design_turns").withWriteConcern(WriteConcern.MAJORITY).withReadPreference(ReadPreference.primary());
    docs = database.getCollection("project_design_revisions")
        .withWriteConcern(WriteConcern.MAJORITY).withReadPreference(ReadPreference.primary());
  }
  public void initializeIndexes() {
    docs.createIndex(compoundIndex(ascending("projectId"), descending("version")));
    docs.createIndex(ascending("authorId"));
    turns.createIndex(compoundIndex(ascending("employee"),descending("_id")));
    turns.createIndex(compoundIndex(ascending("project","employee","mode"),descending("_id")));
    turns.createIndex(compoundIndex(ascending("project","employee","mode","turnId")),new com.mongodb.client.model.IndexOptions().unique(true));
  }
  public Optional<ProjectDesign.Document> current(String projectId) {
    return read(docs.find(eq("projectId", projectId)).sort(new Document("version",-1)).first());
  }
  public Optional<ProjectDesign.Document> revision(String projectId, long version) {
    return read(docs.find(eq("_id", projectId + "/" + version)).first());
  }
  private Optional<ProjectDesign.Document> read(Document row) {
    return Optional.ofNullable(row).map(d -> new ProjectDesign.Document(d.getLong("version"), d.getString("title"),
        d.getString("body"), d.getString("authorId"), d.getDate("updatedAt").toInstant()));
  }
  public boolean append(String projectId, ProjectDesign.Document revision) {
    var row = new Document("_id", projectId + "/" + revision.version()).append("projectId", projectId)
        .append("version", revision.version()).append("title", revision.title()).append("body", revision.body())
        .append("authorId", revision.authorId()).append("updatedAt", Date.from(revision.updatedAt()));
    try {
      docs.insertOne(row);
      return true;
    } catch (MongoWriteException conflict) {
      if (conflict.getError().getCategory() != ErrorCategory.DUPLICATE_KEY) throw conflict;
      return false;
    }
  }
  public java.util.List<ProjectDesign.RecentTopic> recentTopics(String employee) {
    var pipeline=java.util.List.of(com.mongodb.client.model.Aggregates.match(eq("employee",employee)),
        com.mongodb.client.model.Aggregates.group(new Document("project","$project").append("mode","$mode"),
            com.mongodb.client.model.Accumulators.max("latest","$_id")),
        com.mongodb.client.model.Aggregates.sort(com.mongodb.client.model.Sorts.descending("latest")),com.mongodb.client.model.Aggregates.limit(16));
    return turns.aggregate(pipeline).map(d->{var key=d.get("_id",Document.class);
      return new ProjectDesign.RecentTopic(key.getString("project"),key.getString("mode"),"");
    }).into(new java.util.ArrayList<>());
  }
  public java.util.List<ProjectDesign.TopicTurn> topic(String project,String employee,String mode) {
    var result=new java.util.ArrayList<ProjectDesign.TopicTurn>();
    for (var d : turns.find(and(eq("project",project),eq("employee",employee),eq("mode",mode))).sort(descending("_id")).limit(40)) {
      result.add(new ProjectDesign.TopicTurn(java.util.UUID.fromString(d.getString("turnId")),d.getString("section"),
          d.getString("question"),d.getString("answer"),d.getString("insertText")));
    }
    java.util.Collections.reverse(result);
    return result;
  }
  public void appendTurn(String project,String employee,String mode,ProjectDesign.TopicTurn turn) {
    turns.insertOne(new Document("project",project).append("employee",employee).append("mode",mode)
        .append("turnId",turn.id().toString()).append("section",turn.section()).append("question",turn.question())
        .append("answer",turn.answer()).append("insertText",turn.insertText()));
  }
  public void checkPersonDeletion(String id) {
    if (docs.countDocuments(eq("authorId", id)) > 0 || turns.countDocuments(eq("employee",id)) > 0) throw new IllegalStateException("人员仍被项目技术文档引用");
  }
  public void checkOrganizationDeletion(String id) {}
}
