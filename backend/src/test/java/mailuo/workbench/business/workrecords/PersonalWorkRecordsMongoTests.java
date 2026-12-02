package mailuo.workbench.business.workrecords;

import static org.junit.jupiter.api.Assertions.*;
import com.mongodb.client.MongoClients;
import java.time.LocalDate;
import java.util.*;
import mailuo.workbench.business.workrecords.adapter.out.mongo.MongoPersonalRecords;
import mailuo.workbench.business.workrecords.api.WorkRecords.*;
import mailuo.workbench.business.workrecords.application.PersonalWorkRecords;
import mailuo.workbench.platform.identity.api.Actor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import tools.jackson.databind.json.JsonMapper;

@EnabledIfEnvironmentVariable(named = "MAILUO_DIRECTORY_TEST_MONGO", matches = ".+")
class PersonalWorkRecordsMongoTests {
  private final Actor me = new Actor("me"), colleague = new Actor("colleague", true);
  private final LocalDate day = LocalDate.parse("2026-12-01");
  private Input hours(String title, String project, long version) {
    return new Input(version, Kind.HOURS, day, title, "完成核对", 75, project, null);
  }
  @Test void personalRecordsPersistWithOwnerIsolationProjectChecksAndAnExplicitReportCommit() {
    try (var client = MongoClients.create(System.getenv("MAILUO_DIRECTORY_TEST_MONGO"))) {
      var db = client.getDatabase("mailuo_qa_work_records_" + UUID.randomUUID().toString().replace("-", ""));
      try {
        var store = new MongoPersonalRecords(db, JsonMapper.builder().build());
        var projects = new HashSet<>(List.of("my-project"));
        var records = new PersonalWorkRecords(store, (actor, id) -> actor.equals(me) && projects.contains(id));
        String hours = UUID.randomUUID().toString(), objective = UUID.randomUUID().toString();
        assertThrows(IllegalArgumentException.class, () -> records.save(me, hours, hours("未参与", "hidden", 0)));
        var first = records.save(me, hours, hours("设备联调", "my-project", 0));
        assertEquals(first, records.save(me, hours, hours("设备联调", "my-project", 0)));
        assertThrows(IllegalStateException.class, () -> records.save(me, hours, hours("覆盖", null, 0)));
        records.save(colleague, hours, hours("同事工作", null, 0));
        records.save(me, UUID.randomUUID().toString(), new Input(0, Kind.GROWTH, day.plusDays(5), "学会验收", "周日留档", null, null, null));
        records.save(me, UUID.randomUUID().toString(), new Input(0, Kind.GROWTH, day.plusDays(6), "下周学习", "", null, null, null));
        records.save(me, objective, new Input(0, Kind.OBJECTIVE, day.minusMonths(1), "推进交付", "", null, null,
            List.of(new KeyResult("完成三项验收", 20))));
        records.save(me, objective, new Input(1, Kind.OBJECTIVE, day.minusMonths(1), "推进交付", "", null, null,
            List.of(new KeyResult("完成三项验收", 60))));
        assertThrows(IllegalArgumentException.class, () -> records.save(me, objective, new Input(2, Kind.OBJECTIVE, day,
            "推进交付", "", null, null, List.of(new KeyResult("完成三项验收", 120)))));
        var week = records.week(me, day);
        assertEquals(LocalDate.parse("2026-11-30"), week.start());
        assertEquals(List.of(first), week.hours());
        assertEquals(1, week.growth().size());
        assertEquals(60, week.objectives().getFirst().results().getFirst().progress());
        var draft = records.draft(me, day).body();
        assertTrue(draft.contains("设备联调") && draft.contains("75 分钟") && draft.contains("学会验收"));
        assertFalse(draft.contains("下周学习") || draft.contains("同事工作"));
        assertNull(records.week(me, day).report());
        String report = "week-" + week.start();
        var saved = records.save(me, report, new Input(0, Kind.REPORT, day, null, draft + "\n人工结论", null, null, null));
        var restarted = new PersonalWorkRecords(new MongoPersonalRecords(db, JsonMapper.builder().build()), (actor,id) -> false);
        assertEquals(saved, restarted.week(me, day.plusDays(4)).report());
        assertNull(restarted.week(colleague, day).report());
        projects.clear();
        assertThrows(IllegalArgumentException.class, () -> records.save(me, hours, hours("失去项目资格", "my-project", 1)));
        assertEquals("同事工作", records.week(colleague, day).hours().getFirst().title());
      } finally { db.drop(); }
    }
  }
}
