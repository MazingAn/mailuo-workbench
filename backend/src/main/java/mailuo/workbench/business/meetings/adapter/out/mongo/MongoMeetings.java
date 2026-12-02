package mailuo.workbench.business.meetings.adapter.out.mongo;

import static com.mongodb.client.model.Filters.*;
import com.mongodb.*;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Indexes;
import java.time.Instant;
import java.util.*;
import mailuo.workbench.business.meetings.domain.MeetingRecord;
import mailuo.workbench.business.meetings.api.MeetingFile.CalendarBlock;
import mailuo.workbench.business.meetings.api.MeetingFile.TaskSource;
import mailuo.workbench.business.meetings.api.MeetingFile.Status;
import mailuo.workbench.business.meetings.port.out.MeetingStore;
import mailuo.workbench.platform.directory.api.DirectoryReferenceGuard;
import org.bson.Document;
import tools.jackson.databind.json.JsonMapper;

public final class MongoMeetings implements MeetingStore, DirectoryReferenceGuard {
  private final MongoCollection<Document> records;
  private final MongoCollection<Document> calendar;
  private final JsonMapper json;
  public MongoMeetings(MongoDatabase database, JsonMapper json) {
    this.json = json;
    records = database.getCollection("meetings").withReadPreference(ReadPreference.primary()).withWriteConcern(WriteConcern.MAJORITY);
    records.createIndex(Indexes.compoundIndex(Indexes.ascending("members"), Indexes.descending("startAt", "_id")));
    records.createIndex(Indexes.ascending("taskOrganizations"));
    records.createIndex(Indexes.ascending("confirmedTasks"));
    calendar = database.getCollection("personal_calendar_blocks").withReadPreference(ReadPreference.primary()).withWriteConcern(WriteConcern.MAJORITY);
    calendar.createIndex(Indexes.ascending("owner", "startAt", "endAt"));
  }
  private MeetingRecord decode(Document d) { return json.readValue(d.getString("data"), MeetingRecord.class); }
  public Optional<MeetingRecord> find(String id) {
    return Optional.ofNullable(records.find(eq("_id", id)).first()).map(this::decode);
  }
  public List<MeetingRecord> forMember(String id, int offset, int limit) {
    return records.find(eq("members", id)).sort(Indexes.descending("startAt", "_id")).skip(offset)
        .limit(limit).map(this::decode).into(new ArrayList<>());
  }
  public List<mailuo.workbench.business.meetings.api.MeetingFile.PublishedMinutes> recentMinutes(String member) {
    var result = new ArrayList<mailuo.workbench.business.meetings.api.MeetingFile.PublishedMinutes>();
    var selection = and(eq("members", member), or(eq("meetingStatus", "CONFIRMED"), exists("meetingStatus", false)));
    // Older records have no summary projection. Decode them only after filtering by membership.
    try (var cursor = records.find(selection).sort(Indexes.descending("startAt", "_id"))
        .projection(new Document("topic", 1).append("startAt", 1).append("minuteExcerpt", 1)
            .append("actionOwners", 1).append("meetingStatus", 1)).batchSize(8).iterator()) {
      while (cursor.hasNext() && result.size() < 3) {
        var row = cursor.next();
        var id = row.getString("_id");
        String excerpt = row.getString("minuteExcerpt");
        List<String> owners = row.getList("actionOwners", String.class, List.of());
        if (row.getString("meetingStatus") == null) {
          var legacy = records.find(and(eq("_id", id), eq("members", member))).first();
          if (legacy == null) continue;
          var meeting = decode(legacy);
          if (meeting.status() != Status.CONFIRMED || meeting.minutes() == null) continue;
          excerpt = excerpt(meeting.minutes().summary());
          owners = meeting.assignments().stream().map(a -> a.action().ownerId()).toList();
        }
        int mine = (int) owners.stream().filter(member::equals).count();
        result.add(new mailuo.workbench.business.meetings.api.MeetingFile.PublishedMinutes(id, row.getString("topic"),
            row.getDate("startAt").toInstant(), excerpt, mine));
      }
    }
    return List.copyOf(result);
  }
  private static String excerpt(String value) {
    if (value == null) return "";
    return value.codePointCount(0, value.length()) > 140 ? value.substring(0, value.offsetByCodePoints(0, 140)) + "…" : value;
  }

  public Optional<TaskSource> confirmedTaskSource(String taskId, String member) {
    var row = records.find(and(eq("confirmedTasks", taskId), eq("members", member)))
        .projection(new Document("topic", 1)).first();
    return Optional.ofNullable(row).map(d -> new TaskSource(d.getString("_id"), d.getString("topic")));
  }
  public List<Busy> busy(List<String> people, Instant from, Instant to) {
    var intervals = records.find(and(in("members", people), lt("startAt", Date.from(to)), gt("endAt", Date.from(from))))
        .projection(new Document("startAt", 1).append("endAt", 1))
        .map(d -> new Busy(d.getDate("startAt").toInstant(), d.getDate("endAt").toInstant())).into(new ArrayList<>());
    calendar.find(and(in("owner", people), lt("startAt", Date.from(to)), gt("endAt", Date.from(from))))
        .projection(new Document("startAt", 1).append("endAt", 1).append("_id", 0))
        .map(d -> new Busy(d.getDate("startAt").toInstant(), d.getDate("endAt").toInstant())).into(intervals);
    return intervals;
  }
  private CalendarBlock block(Document row) {
    return new CalendarBlock(row.getString("blockId"), row.getString("title"), row.getDate("startAt").toInstant(), row.getDate("endAt").toInstant());
  }
  public List<CalendarBlock> calendar(String owner, Instant from, Instant to) {
    return calendar.find(and(eq("owner", owner), lt("startAt", Date.from(to)), gt("endAt", Date.from(from))))
        .sort(Indexes.ascending("startAt", "_id")).map(this::block).into(new ArrayList<>());
  }
  public CalendarBlock addBlock(String owner, CalendarBlock entry) {
    var key = new Document("owner", owner).append("id", entry.id());
    var row = new Document("_id", key).append("owner", owner).append("blockId", entry.id()).append("title", entry.title())
        .append("startAt", Date.from(entry.startAt())).append("endAt", Date.from(entry.endAt()));
    try { calendar.insertOne(row); return block(row); }
    catch (MongoWriteException e) {
      if (e.getError().getCategory() != ErrorCategory.DUPLICATE_KEY) throw e;
      var prior = calendar.find(eq("_id", key)).first();
      if (prior != null && block(prior).equals(block(row))) return block(prior);
      throw new IllegalStateException("日历编号已用于其他占用时间");
    }
  }
  public void removeBlock(String owner, String id) {
    calendar.deleteOne(and(eq("owner", owner), eq("blockId", id)));
  }
  public boolean save(MeetingRecord record, long expected) {
    var row = new Document("_id", record.id()).append("members", record.memberIds())
        .append("topic", record.topic()).append("confirmedTasks", record.status() == Status.CONFIRMED
            ? record.assignments().stream().map(MeetingRecord.Assignment::taskId).toList() : List.of())
        .append("startAt", Date.from(record.startAt())).append("endAt", Date.from(record.endAt()))
        .append("version", record.version()).append("data", json.writeValueAsString(record))
        .append("taskOrganizations", record.assignments().stream().map(MeetingRecord.Assignment::organizationId).distinct().toList());
    row.append("meetingStatus", record.status().name());
    if (record.status() == Status.CONFIRMED && record.minutes() != null) {
      row.append("minuteExcerpt", excerpt(record.minutes().summary()))
          .append("actionOwners", record.assignments().stream().map(a -> a.action().ownerId()).toList());
    }
    if (expected > 0) return records.replaceOne(and(eq("_id", record.id()), eq("version", expected)), row).getMatchedCount() == 1;
    try { records.insertOne(row); return true; }
    catch (MongoWriteException e) { if (e.getError().getCategory() == ErrorCategory.DUPLICATE_KEY) return false; throw e; }
  }
  @Override public void checkPersonDeletion(String id) {
    if (records.find(eq("members", id)).projection(new Document("_id", 1)).first() != null
        || calendar.find(eq("owner", id)).projection(new Document("_id", 1)).first() != null)
      throw new IllegalStateException("会议已引用该员工");
  }
  @Override public void checkOrganizationDeletion(String id) {
    if (records.find(eq("taskOrganizations", id)).projection(new Document("_id", 1)).first() != null)
      throw new IllegalStateException("会议任务已引用该部门");
  }
}
