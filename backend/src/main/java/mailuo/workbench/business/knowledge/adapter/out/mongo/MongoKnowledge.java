package mailuo.workbench.business.knowledge.adapter.out.mongo;

import static com.mongodb.client.model.Filters.*;
import static com.mongodb.client.model.Updates.setOnInsert;
import com.mongodb.ReadPreference;
import com.mongodb.WriteConcern;
import com.mongodb.MongoWriteException;
import com.mongodb.client.*;
import com.mongodb.client.model.*;
import mailuo.workbench.business.knowledge.api.KnowledgeFile.Space;
import mailuo.workbench.business.knowledge.port.out.KnowledgeStore;
import mailuo.workbench.platform.directory.api.DirectoryReferenceGuard;
import org.bson.Document;
import tools.jackson.databind.json.JsonMapper;

public final class MongoKnowledge implements KnowledgeStore, DirectoryReferenceGuard {
  private final MongoCollection<Document> spaces;
  private final JsonMapper json;
  public MongoKnowledge(MongoDatabase database, JsonMapper json) {
    this.json = json;
    spaces = database.getCollection("project_knowledge_spaces").withReadPreference(ReadPreference.primary()).withWriteConcern(WriteConcern.MAJORITY);
  }
  public Space initialize(Space proposed) {
    Document row;
    try {
      row = spaces.findOneAndUpdate(eq("_id", proposed.projectId()),
          Updates.combine(setOnInsert("data", json.writeValueAsString(proposed)), setOnInsert("version", 1L),
              setOnInsert("initializedBy", proposed.initializedBy())),
          new FindOneAndUpdateOptions().upsert(true).returnDocument(ReturnDocument.AFTER));
    } catch (MongoWriteException duplicate) {
      if (duplicate.getError().getCode() != 11000) throw duplicate;
      row = spaces.find(eq("_id", proposed.projectId())).first();
    }
    return json.readValue(row.getString("data"), Space.class);
  }
  public boolean replace(Space space, long expected) {
    return spaces.updateOne(and(eq("_id", space.projectId()), eq("version", expected)),
        Updates.combine(Updates.set("data", json.writeValueAsString(space)), Updates.set("version", space.version()))).getMatchedCount() == 1;
  }
  @Override public void checkPersonDeletion(String id) {
    if (spaces.countDocuments(eq("initializedBy", id)) > 0) throw new IllegalStateException("人员仍被知识空间初始化记录引用");
  }
  @Override public void checkOrganizationDeletion(String id) {}
}
