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
  private final MongoCollection<Document> docs;

  public MongoDesignDocuments(MongoDatabase database) {
    docs = database.getCollection("project_design_revisions")
        .withWriteConcern(WriteConcern.MAJORITY).withReadPreference(ReadPreference.primary());
  }
  public void initializeIndexes() {
    docs.createIndex(compoundIndex(ascending("projectId"), descending("version")));
    docs.createIndex(ascending("authorId"));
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
  public void checkPersonDeletion(String id) {
    if (docs.countDocuments(eq("authorId", id)) > 0) throw new IllegalStateException("人员仍被项目技术文档引用");
  }
  public void checkOrganizationDeletion(String id) {}
}
