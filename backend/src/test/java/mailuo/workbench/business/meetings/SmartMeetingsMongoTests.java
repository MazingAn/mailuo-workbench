package mailuo.workbench.business.meetings;

import static mailuo.workbench.business.meetings.api.MeetingFile.*;
import static org.junit.jupiter.api.Assertions.*;
import com.mongodb.ConnectionString;
import com.mongodb.client.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import mailuo.workbench.bootstrap.ops.WorkstationDirectoryWriter;
import mailuo.workbench.business.meetings.adapter.out.mongo.MongoMeetings;
import mailuo.workbench.business.meetings.adapter.out.model.MeetingModel;
import mailuo.workbench.ai.modelgateway.api.ModelExecution;
import mailuo.workbench.business.meetings.application.SmartMeetings;
import mailuo.workbench.business.meetings.domain.MeetingRecord;
import mailuo.workbench.business.meetings.port.out.*;
import mailuo.workbench.platform.identity.api.*;
import mailuo.workbench.platform.task.adapter.out.mongo.*;
import mailuo.workbench.platform.task.api.MeetingWorkItems;
import mailuo.workbench.platform.task.domain.WorkTask;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import tools.jackson.databind.json.JsonMapper;

@EnabledIfEnvironmentVariable(named = "MAILUO_DIRECTORY_TEST_MONGO", matches = ".+")
class SmartMeetingsMongoTests {
  static final Instant START = Instant.parse("2026-11-30T01:00:00Z");
  final Clock clock = Clock.fixed(START, ZoneId.of("Asia/Shanghai"));
  final Actor host = new Actor("h"), guest = new Actor("g"), chief = new Actor("d"), outsider = new Actor("other");
  MongoClient client;
  MongoDatabase database;
  MongoMeetings store;
  MongoWorkTasks tasks;
  MongoMeetingWorkItems delivery;
  SmartMeetings service;
  WorkstationDirectoryWriter writer;
  private final MeetingPeople people = new MeetingPeople() {
    public Optional<Employee> active(String id) {
      return List.of("h", "g", "d", "other").contains(id) ? Optional.of(new Employee(new Person(id, "姓名-" + id), "office")) : Optional.empty();
    }
    public List<Person> search(String query) { return List.of(new Person("g", "姓名-g")); }
  };
  private final ResourceAccess permissions = new ResourceAccess() {
    public boolean permits(Actor actor, String permission, String org, String employee) {
      return actor.employeeId().equals("d") && permission.equals("meetings.confirm") && "office".equals(org) && employee.equals("h");
    }
    public void require(Actor actor, String perm, String org, String employee) {
      if (!permits(actor, perm, org, employee)) throw new AccessDenied();
    }
  };
  private class Analyst implements MeetingAnalyst {
    public List<String> agenda(Actor actor, String topic, List<Material> materials) { return List.of("核对" + topic); }
    public Insights insights(Actor actor, MeetingRecord meeting) { return new Insights(List.of("现场"), List.of("核对工时")); }
    public Minutes minutes(Actor actor, MeetingRecord meeting) {
      return new Minutes("根据 " + meeting.segments().size() + " 段真实转写归纳", List.of("同意核对"), List.of(
          new Action("a", "核对工时", "g"), new Action("b", "发送清单", null)), clock.instant());
    }
  }
  SmartMeetings application(MeetingAnalyst analyst, MeetingWorkItems work) {
    return new SmartMeetings(store, people, work, analyst, permissions, clock);
  }
  @Test void quotaBlockPreservesAvailableTimesAndTranscriptAndAcceptsManualAgenda() {
    var quota = new ModelExecution.Blocked(ModelExecution.Block.DAILY_QUOTA,"需预留 600，可用 500");
    service = application(new Analyst() {
      public List<String> agenda(Actor actor, String topic, List<Material> materials) { throw quota; }
      public Minutes minutes(Actor actor, MeetingRecord meeting) { throw quota; }
    }, delivery);
    var plan = service.plan(host,new PlanRequest("交付安排",List.of("g"),START,START.plusSeconds(7200),30,List.of()));
    assertFalse(plan.slots().isEmpty());
    assertTrue(plan.agenda().isEmpty());
    assertTrue(plan.agendaNotice().contains("可用 500"));
    var id = service.create(host, create("manual")).id();
    service.append(host,id,new Append("s","保留发言","主持人"));
    assertThrows(ModelExecution.Blocked.class,() -> service.minutes(host,id));
    assertEquals("保留发言",service.read(host,id).segments().getFirst().text());
    assertNull(service.read(host,id).minutes());
    assertThrows(SmartMeetings.Missing.class,() -> service.insights(outsider,id));
  }
  @BeforeEach void setUp() {
    var uri = System.getenv("MAILUO_DIRECTORY_TEST_MONGO");
    client = MongoClients.create(uri);
    database = client.getDatabase("mailuo_qa_meeting_" + UUID.randomUUID().toString().replace("-", ""));
    store = new MongoMeetings(database, JsonMapper.builder().build());
    tasks = new MongoWorkTasks(database);
    delivery = new MongoMeetingWorkItems(database, tasks, clock);
    service = application(new Analyst(), delivery);
    writer = new WorkstationDirectoryWriter(new ConnectionString("mongodb://localhost/" + database.getName()));
  }
  @AfterEach void tearDown() {
    if (database != null) try { database.drop(); } finally { client.close(); }
  }
  Create create(String key) {
    return new Create(key, "交付安排", List.of("g","d"), START, START.plusSeconds(1800), List.of("确认交付"),
        List.of(new Material("资料", "https://example.org/work")),null);
  }
  Meeting draft() {
    var m = writer.call(() -> service.create(host, create("req")));
    service.append(guest, m.id(), new Append("s", "我会核对工时，随后发送清单", "访客"));
    return service.minutes(host, m.id());
  }
  @Test void hostCorrectionRebuildsDraftFromSourceAndStaleSignoffCannotDeliver() {
    var json = JsonMapper.builder().build();
    mailuo.workbench.ai.modelgateway.api.MeetingInference gateway = (actor,operation,system,input) -> {
            var segment = json.readTree(input).path("segments").get(0);
            assertEquals("capture_1",segment.path("speakerGroupId").asText());
            // 故意始终猜成录音人。服务端从确切原文及主持人确认的绑定核实待办归属。
            return """
                {"summary":"%s承诺核对工时","decisions":[],"actions":[{"title":"核对工时","ownerId":"h","sourceSegmentId":"S1","quote":"我来核对工时"}]}
                """.formatted(segment.path("speaker").asText());
    };
    service = application(new MeetingModel(gateway,json,clock),delivery);
    var id = service.create(host,create("bound")).id();
    var first = new Append("s1","我来核对工时","伪造姓名","capture_1");
    var m = service.append(host,id,first);
    assertEquals("发言人 1",m.segments().getFirst().speaker());
    var anonymous = service.minutes(host,id);
    assertNull(anonymous.minutes().actions().getFirst().ownerId());
    var initial = new SpeakerBinding("capture_1","d",0L);
    assertFalse(service.read(chief,id).canBindSpeakers());
    assertThrows(AccessDenied.class,() -> service.bindSpeaker(chief,id,initial));
    assertThrows(SmartMeetings.Missing.class,() -> service.bindSpeaker(outsider,id,initial));
    assertThrows(IllegalArgumentException.class,() -> service.bindSpeaker(host,id,new SpeakerBinding("capture_1","other",0L)));
    var initialBinding = service.bindSpeaker(host,id,initial);
    assertNull(initialBinding.minutes()); assertEquals(Status.IN_PROGRESS,initialBinding.status());
    assertEquals(initialBinding,service.bindSpeaker(host,id,initial));
    assertEquals(initialBinding,service.append(host,id,first));
    var old = service.minutes(host,id);
    assertEquals("d",old.minutes().actions().getFirst().ownerId());
    var corrected = service.bindSpeaker(host,id,new SpeakerBinding("capture_1","g",1L));
    assertNull(corrected.minutes());
    assertEquals(new SpeakerGroup("capture_1","发言人 1","g",2L),corrected.speakerGroups().getFirst());
    assertThrows(IllegalStateException.class,() -> service.bindSpeaker(host,id,initial));
    service.append(guest,id,new Append("s2","补充说明",null,"capture_1"));
    var draft = service.minutes(host,id);
    assertTrue(draft.minutes().summary().contains("姓名-g"));
    assertTrue(draft.segments().stream().allMatch(s -> s.speaker().equals("姓名-g")));
    assertEquals(List.of(new Action("action-1","核对工时","g")),draft.minutes().actions());
    assertEquals("s1",draft.minutes().sources().get("action-1"));
    assertThrows(IllegalStateException.class,() -> service.confirm(host,id,new Confirmation(old.minutes().actions(),old.version())));
    assertThrows(IllegalStateException.class,() -> service.confirm(host,id,new Confirmation(old.minutes().actions())));
    assertEquals(0,database.getCollection("work_tasks").countDocuments());
    var signed = new Confirmation(draft.minutes().actions(),draft.version());
    var finished = service.confirm(host,id,signed);
    assertEquals(finished,service.confirm(host,id,signed));
    assertThrows(IllegalStateException.class,() -> service.bindSpeaker(host,id,new SpeakerBinding("capture_1","h",2L)));
    assertEquals(1,database.getCollection("work_tasks").countDocuments());
    assertEquals("g",tasks.find(finished.tasks().getFirst().taskId()).orElseThrow().ownerId());
  }

  @Test void concurrentFirstSegmentsAndBindingsPreserveOneMeetingScopedGroup() throws Exception {
    var id = service.create(host,create("race")).id();
    try (var pool = Executors.newFixedThreadPool(2)) {
      var result = pool.invokeAll(List.of(
          () -> service.append(host,id,new Append("first","甲段",null,"voice")),
          () -> service.append(guest,id,new Append("second","乙段",null,"voice"))));
      for (var saved : result) assertNotNull(saved.get());
      var group = service.read(host,id).speakerGroups();
      assertEquals(List.of(new SpeakerGroup("voice","发言人 1",null,0L)),group);
      var writes = new ArrayList<Callable<Boolean>>();
      for (var participant : List.of("h","g")) writes.add(() -> {
        try { service.bindSpeaker(host,id,new SpeakerBinding("voice",participant,0L)); return true; }
        catch (IllegalStateException conflict) { return false; }
      });
      var attempts = pool.invokeAll(writes);
      assertNotEquals(attempts.get(0).get(),attempts.get(1).get());
      var unbound = service.bindSpeaker(host,id,new SpeakerBinding("voice",null,1L));
      assertEquals(2,unbound.segments().size());
      assertTrue(unbound.segments().stream().allMatch(s -> s.speaker().equals("发言人 1")));
      assertTrue(service.highlight(guest,id,new Highlight("first",true)).segments().stream()
          .allMatch(s -> s.speakerGroupId().equals("voice")));
    }
  }
  @Test void highlightPersistsAcrossReadersAndRequiresMeetingMembership() {
    var m = draft();
    var mark = new Highlight("s",true);
    assertThrows(SmartMeetings.Missing.class, () -> service.highlight(outsider,m.id(),mark));
    var highlighted = service.highlight(guest,m.id(),mark);
    assertEquals(highlighted.version(),service.highlight(guest,m.id(),mark).version());
    assertEquals(Boolean.TRUE,service.read(host,m.id()).segments().getFirst().highlighted());
    assertEquals(m.minutes(),highlighted.minutes());
    assertEquals(Boolean.FALSE,service.highlight(host,m.id(),new Highlight("s",false)).segments().getFirst().highlighted());
  }
  @Test void actualCalendarAndTaskDeadlinesInfluenceSlotsWithoutDisclosingPrivateTitles() {
    var busy = new CalendarBlock("b", "私人事项", START, START.plusSeconds(3600));
    assertEquals(busy, service.addBlock(guest, busy));
    assertEquals(busy, service.addBlock(guest, busy));
    assertThrows(IllegalStateException.class, () -> service.addBlock(guest, new CalendarBlock("b","其他内容",busy.startAt(),busy.endAt())));
    assertTrue(service.calendar(host, START, START.plusSeconds(7200)).isEmpty());
    service.removeBlock(host, "b");
    assertEquals(List.of(busy), service.calendar(guest, START, START.plusSeconds(7200)));
    tasks.create(WorkTask.create("source", "私密待办", null, "g", "g", "office", START, START.plusSeconds(5400)));
    var p = service.plan(host, new PlanRequest("现场", List.of("g"), START, START.plusSeconds(6*3600), 30, List.of()));
    assertEquals(3, p.slots().size());
    assertTrue(p.slots().stream().allMatch(s -> s.startAt().isAfter(START.plusSeconds(5400 + 3600))));
    assertFalse(p.toString().contains("私人事项")); assertFalse(p.toString().contains("私密待办"));
    assertTrue(p.taskSource().contains("1 项"));
    assertThrows(IllegalStateException.class, () -> service.create(host, create("conflict")));
    service.removeBlock(guest, "b");
    var meeting = service.create(host, create("conflict"));
    assertEquals(meeting, service.create(host, create("conflict")));
    assertThrows(IllegalStateException.class, () -> service.create(guest, create("another")));
    assertFalse(service.plan(host, new PlanRequest("现场", List.of("g"), START, START.plusSeconds(1800), 15, List.of())).slots().size() > 0);
  }
  @Test void membershipDirectorHostAndVerifiedConfirmationEmitActualRecoverableTasks() {
    var m = draft();
    assertTrue(service.listMine(outsider, 0, 30).isEmpty());
    assertThrows(SmartMeetings.Missing.class, () -> service.read(outsider, m.id()));
    assertThrows(SmartMeetings.Missing.class, () -> service.insights(outsider, m.id()));
    assertThrows(AccessDenied.class, () -> service.minutes(guest, m.id()));
    assertFalse(service.read(guest, m.id()).canConfirm());
    assertTrue(service.read(chief, m.id()).canConfirm());
    assertEquals(List.of("现场"), service.insights(guest, m.id()).keywords());
    assertEquals(0, database.getCollection("work_tasks").countDocuments());
    var commands = new Confirmation(List.of(new Action("a","对照现场工时","g",LocalDate.of(2026,12,4)), new Action("b","整理附件","h")));
    assertThrows(AccessDenied.class, () -> service.confirm(guest, m.id(), commands));
    assertThrows(IllegalArgumentException.class, () -> service.confirm(host, m.id(), new Confirmation(List.of(new Action("injected","任务","g")))));
    assertThrows(IllegalArgumentException.class, () -> service.confirm(host, m.id(), new Confirmation(List.of(new Action("a","任务","other")))));
    var count = new AtomicInteger();
    var interrupted = application(new Analyst(), new MeetingWorkItems() {
      public Load workload(List<String> ids) { return delivery.workload(ids); }
      public void deliver(String id, String title, String by, String owner, String org, Instant dueAt) {
        if (count.incrementAndGet() == 2) throw new IllegalStateException("模拟任务库瞬时中断");
        delivery.deliver(id, title, by, owner, org, dueAt);
      }
    });
    assertThrows(IllegalStateException.class, () -> interrupted.confirm(chief, m.id(), commands));
    assertEquals(1, database.getCollection("work_tasks").countDocuments());
    var pending = service.read(chief, m.id());
    assertEquals(Status.CONFIRMING, pending.status()); assertEquals(commands.actions(), pending.minutes().actions());
    assertTrue(pending.tasks().isEmpty());
    var result = service.confirm(host, m.id(), commands);
    assertEquals(Status.CONFIRMED, result.status());
    assertEquals(2, result.tasks().size());
    result.tasks().forEach(r -> {
      var saved = tasks.find(r.taskId()).orElseThrow();
      assertEquals(r.dueOn() == null ? null : r.dueOn().plusDays(1).atStartOfDay(clock.getZone()).toInstant().minusMillis(1), saved.dueAt());
      assertEquals(r.ownerId(), saved.ownerId()); assertEquals(r.title(), saved.title());
      assertEquals("d", saved.creatorId()); assertEquals("office", saved.organizationId());
      assertEquals(new TaskSource(m.id(),m.topic()), service.taskSource(guest, r.taskId()));
      assertThrows(SmartMeetings.Missing.class, () -> service.taskSource(outsider,r.taskId()));
    });
    assertThrows(SmartMeetings.Missing.class, () -> service.taskSource(guest,"ordinary-task"));
    assertEquals(result, service.confirm(host, m.id(), commands));
    assertThrows(IllegalStateException.class, () -> service.confirm(host, m.id(), new Confirmation(List.of())));
    assertEquals(2, database.getCollection("work_tasks").countDocuments());
  }
  @Test void simultaneousMeetingBookingsAdmitOnlyOneAndTranscriptReplaysAreSafe() throws Exception {
    var gate = new CountDownLatch(1);
    try (var pool = Executors.newFixedThreadPool(2)) {
      var futures = new ArrayList<Future<Meeting>>();
      for (String key : List.of("one","two")) futures.add(pool.submit(() -> {
        gate.await();
        try { return writer.call(() -> service.create(host, create(key))); } catch (IllegalStateException conflict) { return null; }
      }));
      gate.countDown();
      var a = futures.get(0).get(5, TimeUnit.SECONDS); var b = futures.get(1).get(5, TimeUnit.SECONDS);
      assertTrue((a == null) != (b == null)); var m = a == null ? b : a;
      var seg = new Append("s1","已确认交付","本人");
      var f1 = pool.submit(() -> service.append(host, m.id(), seg));
      var f2 = pool.submit(() -> service.append(host, m.id(), seg));
      assertEquals(1, f1.get().segments().size()); assertEquals(1, f2.get().segments().size());
      assertThrows(IllegalStateException.class, () -> service.append(host, m.id(), new Append("s1","另一段","本人")));
      assertThrows(IllegalStateException.class, () -> service.append(guest, m.id(), seg));
      assertThrows(SmartMeetings.Missing.class, () -> service.append(outsider, m.id(), seg));
      var extracting = new CountDownLatch(1); var resume = new CountDownLatch(1);
      var slow = application(new Analyst() {
        @Override public Minutes minutes(Actor actor, MeetingRecord meeting) {
          extracting.countDown();
          try { if (!resume.await(5, TimeUnit.SECONDS)) throw new AssertionError(); }
          catch (InterruptedException e) { throw new AssertionError(e); }
          return super.minutes(actor, meeting);
        }
      }, delivery);
      var calculation = pool.submit(() -> slow.minutes(host, m.id()));
      assertTrue(extracting.await(5, TimeUnit.SECONDS));
      service.append(guest, m.id(), new Append("s2","补充证据","参会人"));
      resume.countDown();
      assertInstanceOf(IllegalStateException.class, assertThrows(ExecutionException.class, calculation::get).getCause());
      assertNull(service.read(host, m.id()).minutes());
      assertTrue(service.minutes(host, m.id()).minutes().summary().contains("2 段"));
      assertThrows(IllegalStateException.class, () -> service.append(guest, m.id(), new Append("closed","晚到内容","")));
    }
  }
}
