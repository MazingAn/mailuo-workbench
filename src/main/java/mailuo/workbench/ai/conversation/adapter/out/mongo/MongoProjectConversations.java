package mailuo.workbench.ai.conversation.adapter.out.mongo;
import static com.mongodb.client.model.Filters.*;
import com.mongodb.client.*;
import com.mongodb.*;
import java.util.*;
import mailuo.workbench.ai.conversation.api.ResourceContext.SharedNote;
import mailuo.workbench.ai.conversation.port.out.ProjectConversationStore;
import mailuo.workbench.platform.directory.api.DirectoryReferenceGuard;
import org.bson.Document;
import tools.jackson.databind.json.JsonMapper;
public final class MongoProjectConversations implements ProjectConversationStore,DirectoryReferenceGuard {
  private final MongoCollection<Document> rows;private final JsonMapper json;
  public MongoProjectConversations(MongoDatabase db,JsonMapper json){this.json=json;rows=db.getCollection("project_conversation_context").withReadPreference(ReadPreference.primary()).withWriteConcern(WriteConcern.MAJORITY);rows.createIndex(com.mongodb.client.model.Indexes.compoundIndex(com.mongodb.client.model.Indexes.ascending("projectId"),com.mongodb.client.model.Indexes.descending("recordedAt")));}
  public void append(SharedNote note){var key=json.writeValueAsString(List.of(note.projectId(),note.ownerId(),note.id()));var row=new Document("_id",key).append("projectId",note.projectId()).append("ownerId",note.ownerId()).append("recordedAt",java.util.Date.from(note.recordedAt())).append("data",json.writeValueAsString(note));try{rows.insertOne(row);}catch(MongoWriteException duplicate){if(duplicate.getError().getCode()!=11000)throw duplicate;var old=json.readValue(rows.find(eq("_id",key)).first().getString("data"),SharedNote.class);if(!old.question().equals(note.question())||!old.answer().equals(note.answer())||!old.references().equals(note.references()))throw new IllegalStateException("同一共享编号已用于不同内容");}}
  public List<SharedNote> recent(String id,int limit){return rows.find(eq("projectId",id)).sort(com.mongodb.client.model.Indexes.descending("recordedAt","_id")).limit(limit).map(row->json.readValue(row.getString("data"),SharedNote.class)).into(new ArrayList<>());}
  public void checkPersonDeletion(String id){if(rows.countDocuments(eq("ownerId",id))>0)throw new IllegalStateException("人员仍被项目共享讨论引用");}
  public void checkOrganizationDeletion(String id){}
}
