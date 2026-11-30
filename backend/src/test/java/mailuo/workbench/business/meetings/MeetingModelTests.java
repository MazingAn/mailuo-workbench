package mailuo.workbench.business.meetings;

import static mailuo.workbench.business.meetings.api.MeetingFile.*;
import static org.junit.jupiter.api.Assertions.*;
import java.time.*;
import mailuo.workbench.business.meetings.domain.MeetingDeadline;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import mailuo.workbench.ai.modelgateway.api.ModelExecution;
import mailuo.workbench.business.meetings.adapter.out.model.MeetingModel;
import mailuo.workbench.business.meetings.domain.MeetingRecord;
import mailuo.workbench.business.meetings.port.out.MeetingAnalyst.Unavailable;
import mailuo.workbench.platform.identity.api.Actor;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class MeetingModelTests {
  final JsonMapper json = JsonMapper.builder().build();
  final Clock clock = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC);
  final Actor host = new Actor("he");
  private MeetingModel model(BiFunction<String,JsonNode,String> responder) {
    return new MeetingModel((actor, operation, system, input) -> {
      assertEquals(host,actor);
      return responder.apply(system,json.readTree(input));
    }, json, clock);
  }
  private MeetingRecord meeting(List<Segment> segments) {
    return new MeetingRecord("m", "施工安排", "he", List.of(new Person("he","何主任"),new Person("wang","王华")),
        Instant.EPOCH,Instant.EPOCH.plusSeconds(3600),List.of("安排"),List.of(),segments,null,Status.IN_PROGRESS,1,null,List.of(),null);
  }
  private Segment words(String id, String text) { return new Segment(id,text,"王华",Instant.EPOCH,"he"); }
  @Test void insightsShareSuccessfulInputAcrossMembersAndRetryFailures() throws Exception {
    var calls = new AtomicInteger();
    var entered = new java.util.concurrent.CountDownLatch(1);
    var release = new java.util.concurrent.CountDownLatch(1);
    var analyst = new MeetingModel((actor,op,system,input) -> {
      assertEquals(mailuo.workbench.ai.modelgateway.api.MeetingInference.Operation.INSIGHTS,op);
      if (calls.incrementAndGet() == 1) throw new IllegalStateException("offline");
      entered.countDown();
      try { assertTrue(release.await(5,java.util.concurrent.TimeUnit.SECONDS)); }
      catch (InterruptedException e) { throw new AssertionError(e); }
      return "{\"keywords\":[\"清单\"],\"commitments\":[]}";
    },json,clock);
    var line = new Segment("s","我来整理","发言人 1",Instant.EPOCH,"he",false,"A");
    var anonymous = meeting(List.of(line)).update(Status.IN_PROGRESS,List.of(line),null,null,List.of(),
        List.of(new SpeakerGroup("A","发言人 1",null,0)));
    assertThrows(Unavailable.class,() -> analyst.insights(host,anonymous));
    try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
      var first = executor.submit(() -> analyst.insights(host,anonymous));
      assertTrue(entered.await(5,java.util.concurrent.TimeUnit.SECONDS));
      var second = executor.submit(() -> analyst.insights(new Actor("wang"),anonymous));
      release.countDown();
      assertEquals(first.get(),second.get());
    }
    analyst.insights(host,anonymous);
    assertEquals(2,calls.get());
    var bound = anonymous.update(Status.IN_PROGRESS,List.of(line),null,null,List.of(),List.of(new SpeakerGroup("A","发言人 1","wang",1)));
    analyst.insights(host,bound);
    analyst.insights(host,meeting(List.of(words("new","新发言"))));
    assertEquals(4,calls.get());
  }
  @Test void mapsKnownOwnersPreservesUnassignedAndRequiresTranscriptEvidence() {
    String response = """
        {"summary":"决定周三提交排班表","decisions":["周三提交"],"actions":[
          {"title":"准备排班表","ownerId":"wang","sourceSegmentId":"S1","quote":"我来准备排班表"},
          {"title":"复核排班","ownerId":"outside","sourceSegmentId":"S1","quote":"还要复核"}]}
        """;
    var m = meeting(List.of(words("s","我来准备排班表，周三提交，还要复核")));
    var actual = model((prompt,input) -> {
      assertTrue(prompt.contains("sourceSegmentId")); assertEquals("王华",input.path("participants").get(1).path("name").asText());
      assertTrue(input.path("segments").get(0).path("text").asText().contains("排班")); return response;
    }).minutes(host, m);
    assertEquals(List.of(new Action("action-1","准备排班表","wang"),new Action("action-2","复核排班",null)), actual.actions());
    assertEquals("s",actual.sources().get("action-1"));
    assertEquals(clock.instant(),actual.generatedAt());
    assertThrows(Unavailable.class, () -> model((p,i) -> response.replace("我来准备排班表","并无此事")).minutes(host,m));
    assertThrows(Unavailable.class, () -> model((p,i) -> "{}").minutes(host,m));
    var typo = response.replace("S1","typo");
    assertEquals(actual.actions(),model((p,i) -> typo).minutes(host,m).actions());
    var repeated = meeting(List.of(m.segments().get(0),words("other","我来准备排班表")));
    assertThrows(Unavailable.class, () -> model((p,i) -> typo).minutes(host,repeated));
    assertThrows(Unavailable.class, () -> model((p,i) -> response.replace("S1","S2")).minutes(host,repeated));
  }
  @Test void deadlinesRequireAnExplicitGroundedDayAndUseTheMeetingDate() {
    var meetingDay = LocalDate.of(2026, 12, 31);
    var friday = LocalDate.of(2027, 1, 1);
    var said = "林澜负责清单，本周五交付。";
    assertEquals(friday, MeetingDeadline.resolve("本周五",said,said,meetingDay));
    assertEquals(friday.plusWeeks(1), MeetingDeadline.resolve("下周五","下周五交付","下周五交付",meetingDay));
    assertNull(MeetingDeadline.resolve(null,said,said,meetingDay));
    assertNull(MeetingDeadline.resolve("明天",said,said,meetingDay));
    assertNull(MeetingDeadline.resolve("本周五","本周五交付","暂定本周五交付，时间待确认。",meetingDay));
    assertNull(MeetingDeadline.resolve("本周五","本周五","本周五或下周一交付",meetingDay));
    assertNull(MeetingDeadline.resolve("月底","月底交付","月底交付",meetingDay));
    assertNull(MeetingDeadline.resolve("2026年2月30日","2026年2月30日","2026年2月30日",meetingDay));
  }

  @Test void speakerIdentityOnlyOwnsPersonalCommitmentsAndExplicitAssignmentsHaveTheirOwnEvidence() {
    var lines = List.of(
        new Segment("one","我来提交清单。何主任负责报价。","发言人 1",Instant.EPOCH,"he",false,"A"),
        new Segment("two","我来提交清单。","发言人 2",Instant.EPOCH,"he",false,"B"),
        new Segment("three","我来提交清单。","发言人 3",Instant.EPOCH,"he",false,"C"),
        new Segment("four","他表示：“我来发送资料”。","发言人 1",Instant.EPOCH,"he",false,"A"));
    var m = meeting(lines).update(Status.IN_PROGRESS,lines,null,null,List.of(),List.of(
        new SpeakerGroup("A","发言人 1","wang",1), new SpeakerGroup("B","发言人 2",null,0),
        new SpeakerGroup("C","发言人 3",null,0)));
    var result = model((prompt,input) -> {
      var segments = input.path("segments");
      assertEquals("王华",segments.get(0).path("speaker").asText());
      assertEquals("wang",segments.get(0).path("speakerParticipantId").asText());
      assertTrue(segments.get(1).path("speakerParticipantId").isNull());
      return """
          {"summary":"核对清单与报价","decisions":[],"actions":[
          {"title":"提交清单","ownerId":"he","sourceSegmentId":"S1","quote":"我来提交清单"},
          {"title":"报价","ownerId":"wang","sourceSegmentId":"S1","quote":"何主任负责报价"},
          {"title":"提交清单","ownerId":"he","sourceSegmentId":"S2","quote":"我来提交清单"},
          {"title":"提交清单","ownerId":"he","sourceSegmentId":"S3","quote":"我来提交清单"},
          {"title":"发送资料","ownerId":"wang","sourceSegmentId":"S4","quote":"我来发送资料"}]}
          """;
    }).minutes(host,m);
    assertEquals(Arrays.asList("wang","he",null,null,null),result.actions().stream().map(Action::ownerId).toList());
    assertEquals("three",result.sources().get("action-4"));
  }

  @Test void olderStoredRecordKeepsItsManualSpeakerAndHasNoAnonymousGroups() {
    var old = json.readValue("""
        {"id":"m","topic":"旧记录","hostId":"he","participants":[{"id":"he","name":"何主任"}],"startAt":"1970-01-01T00:00:00Z",
        "endAt":"1970-01-01T01:00:00Z","agenda":[],"materials":[],"segments":[{"id":"s","text":"已核对",
        "speaker":"何主任","recordedAt":"1970-01-01T00:00:00Z","recordedBy":"he"}],"minutes":null,"status":"IN_PROGRESS",
        "version":2,"confirmedBy":null,"assignments":[],"location":null}
        """,MeetingRecord.class);
    assertTrue(old.speakerGroups().isEmpty());
    var shown = old.view(true,true).segments().getFirst();
    assertNull(shown.speakerGroupId()); assertEquals("何主任",shown.speaker());
  }

  @Test void includesBeginningAndEndOfLongMeetingsAndPropagatesModelDenials() {
    var count = new AtomicInteger();
    var segments = List.of(words("early","甲".repeat(8000)),words("middle","乙".repeat(8000)),words("late","丙".repeat(8000)));
    var m = meeting(segments);
    var actual = model((prompt,input) -> {
      count.incrementAndGet();
      var first = input.path("segments").get(0).path("text").asText().substring(0,1);
      return "{\"summary\":\"" + first + "\",\"decisions\":[],\"actions\":[]}";
    }).minutes(host,m);
    assertEquals(3,count.get());
    assertEquals("甲\n\n乙\n\n丙",actual.summary());
    assertThrows(ModelExecution.Blocked.class, () -> model((p,i) -> {
      throw new ModelExecution.Blocked(ModelExecution.Block.DAILY_QUOTA,"额度不足");
    }).minutes(host,m));
  }
  @Test void derivesAgendaAndRecentCommitmentsFromRequestedInputs() {
    var agent = model((prompt,input) -> {
      if (input.has("materials")) {
        assertEquals("施工表",input.path("materials").get(0).asText());
        assertFalse(input.toString().contains("example.org"));
        return "{\"agenda\":[\"核对施工安排\"]}";
      }
      assertEquals("S1",input.path("segments").get(0).path("id").asText());
      return "{\"keywords\":[\"工期\"],\"commitments\":[\"王华明日复核\"]}";
    });
    assertEquals(List.of("核对施工安排"),agent.agenda(host,"主题",List.of(new Material("施工表","https://example.org/private"))));
    assertEquals(List.of("王华明日复核"),agent.insights(host,meeting(List.of(words("s","王华明日复核工期")))).commitments());
  }
}
