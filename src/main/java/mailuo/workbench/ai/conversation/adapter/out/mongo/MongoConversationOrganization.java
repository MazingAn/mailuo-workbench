package mailuo.workbench.ai.conversation.adapter.out.mongo;

import static com.mongodb.client.model.Filters.*;
import com.mongodb.ReadPreference;
import com.mongodb.WriteConcern;
import com.mongodb.MongoWriteException;
import com.mongodb.client.*;
import com.mongodb.client.model.*;
import java.util.*;
import mailuo.workbench.ai.conversation.api.ConversationOrganization.*;
import mailuo.workbench.ai.conversation.port.out.ConversationOrganizationStore;
import mailuo.workbench.platform.directory.api.DirectoryReferenceGuard;
import org.bson.Document;
import tools.jackson.databind.json.JsonMapper;

public final class MongoConversationOrganization implements ConversationOrganizationStore, DirectoryReferenceGuard {
  private final MongoCollection<Document> entries;
  private final JsonMapper json;
  public MongoConversationOrganization(MongoDatabase database, JsonMapper json) {
    this.json = json;
    entries = database.getCollection("conversation_organization").withReadPreference(ReadPreference.primary()).withWriteConcern(WriteConcern.MAJORITY);
    entries.createIndex(Indexes.compoundIndex(Indexes.ascending("owner"), Indexes.descending("updatedAt", "_id")));
  }
  private String key(String owner, Kind kind, String id) { return json.writeValueAsString(List.of(owner, kind.name(), id)); }
  private Stored read(Document row) {
    return new Stored(json.readValue(row.getString("data"), Entry.class), Boolean.TRUE.equals(row.getBoolean("includesDraft")));
  }
  public Optional<Stored> find(String owner, Kind kind, String id) {
    return Optional.ofNullable(entries.find(eq("_id", key(owner, kind, id))).first()).map(this::read);
  }
  public boolean save(String owner, Stored value, long expected) {
    var entry = value.entry();
    var row = new Document("_id", key(owner, entry.kind(), entry.subjectId())).append("owner", owner)
        .append("version", entry.version()).append("includesDraft", value.includesDraft())
        .append("updatedAt", Date.from(entry.updatedAt())).append("data", json.writeValueAsString(entry));
    if (expected > 0) return entries.replaceOne(and(eq("_id", row.getString("_id")), eq("version", expected)), row).getMatchedCount() == 1;
    try { entries.insertOne(row); return true; }
    catch (MongoWriteException duplicate) { if (duplicate.getError().getCode() == 11000) return false; throw duplicate; }
  }
  public List<Stored> list(String owner, int offset, int limit) {
    return entries.find(eq("owner", owner)).sort(Indexes.descending("updatedAt", "_id"))
        .skip(offset).limit(limit).map(this::read).into(new ArrayList<>());
  }
  @Override public void checkPersonDeletion(String id) {
    if (entries.countDocuments(eq("owner", id)) > 0) throw new IllegalStateException("人员仍有对话整理记录");
  }
  @Override public void checkOrganizationDeletion(String id) {}
}
