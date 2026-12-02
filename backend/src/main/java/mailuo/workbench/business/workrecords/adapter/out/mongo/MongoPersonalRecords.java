package mailuo.workbench.business.workrecords.adapter.out.mongo;

import static com.mongodb.client.model.Filters.*;
import com.mongodb.*;
import com.mongodb.client.*;
import com.mongodb.client.model.Indexes;
import java.time.LocalDate;
import java.util.*;
import mailuo.workbench.business.workrecords.api.WorkRecords.*;
import mailuo.workbench.business.workrecords.port.out.PersonalRecordsStore;
import org.bson.Document;
import tools.jackson.databind.json.JsonMapper;

public final class MongoPersonalRecords implements PersonalRecordsStore {
  private final MongoCollection<Document> rows;
  private final JsonMapper json;

  public MongoPersonalRecords(MongoDatabase database, JsonMapper json) {
    rows = database.getCollection("personal_work_records").withReadPreference(ReadPreference.primary()).withWriteConcern(WriteConcern.MAJORITY);
    rows.createIndex(Indexes.ascending("owner", "kind", "day"));
    this.json = json;
  }
  private static Document key(String owner, String id) { return new Document("owner", owner).append("id", id); }
  private Entry read(Document row) { return json.readValue(row.getString("data"), Entry.class); }
  @Override public List<Entry> weekAndObjectives(String owner, LocalDate start, LocalDate end) {
    return rows.find(and(eq("owner", owner), or(eq("kind", Kind.OBJECTIVE.name()),
        and(gte("day", start.toString()), lte("day", end.toString())))))
        .sort(Indexes.ascending("day", "_id")).map(this::read).into(new ArrayList<>());
  }
  @Override public Optional<Entry> find(String owner, String id) {
    return Optional.ofNullable(rows.find(eq("_id", key(owner,id))).first()).map(this::read);
  }
  @Override public boolean save(String owner, Entry next, long expected) {
    var id = key(owner,next.id());
    var row = new Document("_id", id).append("owner", owner).append("day", next.day().toString())
        .append("kind", next.kind().name()).append("version", next.version()).append("data", json.writeValueAsString(next));
    if (expected > 0) return rows.replaceOne(and(eq("_id", id), eq("version", expected)), row).getMatchedCount() == 1;
    try { rows.insertOne(row); return true; }
    catch (MongoWriteException duplicate) {
      if (duplicate.getError().getCategory() != ErrorCategory.DUPLICATE_KEY) throw duplicate;
      return false;
    }
  }
}
