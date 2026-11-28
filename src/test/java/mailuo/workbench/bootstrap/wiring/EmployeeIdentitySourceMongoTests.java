package mailuo.workbench.bootstrap.wiring;

import static org.junit.jupiter.api.Assertions.*;

import com.mongodb.client.*;
import java.time.*;
import java.util.*;
import mailuo.workbench.ai.conversation.adapter.out.mongo.MongoAgentConversations;
import mailuo.workbench.ai.conversation.application.*;
import mailuo.workbench.bootstrap.http.AgentConversationController;
import mailuo.workbench.platform.directory.adapter.out.mongo.MongoDirectory;
import mailuo.workbench.platform.directory.api.DirectoryQuery.Organization;
import mailuo.workbench.platform.directory.application.DirectoryEditor;
import mailuo.workbench.platform.directory.application.WorkplaceDirectory;
import mailuo.workbench.platform.directory.domain.EmployeeProfile;
import mailuo.workbench.platform.identity.api.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;

@EnabledIfEnvironmentVariable(named = "MAILUO_DIRECTORY_TEST_MONGO", matches = ".+")
class EmployeeIdentitySourceMongoTests {
  private final Clock clock = Clock.fixed(Instant.parse("2026-01-10T08:00:00Z"), ZoneOffset.UTC);
  private final Actor reader = new Actor("EMP-R");
  private final Set<String> protectedAccounts = new HashSet<>(Set.of("SYSTEM"));
  private MongoClient client;
  private MongoDatabase db;
  private MongoDirectory store;
  private DirectoryEditor editor;
  private DirectoryAnswerSource source;
  private ResourceContexts resources;

  @BeforeEach void open() {
    client = MongoClients.create(System.getenv("MAILUO_DIRECTORY_TEST_MONGO"));
    db = client.getDatabase("mailuo_qa_employee_identity_" + UUID.randomUUID().toString().replace("-", ""));
    store = new MongoDirectory(db);
    editor = new DirectoryEditor(store, clock);
    editor.ensureOrganization("home", "生产调度室", null);
    editor.ensurePosition("planner", "排程员", "home");
    editor.ensurePerson(reader.employeeId(), "核对员工");
    editor.ensurePerson("QA-042", "黎小组", profile(EmployeeProfile.EmploymentStatus.ACTIVE));
    editor.startAppointment("QA-042", "planner", clock.instant().minusSeconds(60));
    editor.ensureOrganization(new Organization("branch", "协调一组", null, null, "QA-042"));
    source = new DirectoryAnswerSource(new WorkplaceDirectory(store, () -> Set.copyOf(protectedAccounts), clock));
    resources = new ResourceContexts(List.of(source), clock);
  }

  @AfterEach void clean() {
    try { if (db != null) db.drop(); } finally { if (client != null) client.close(); }
  }

  private static EmployeeProfile profile(EmployeeProfile.EmploymentStatus status) {
    return new EmployeeProfile("home", null, status, "13800000000", "private@example.test", null,
        List.of(), List.of(), "私有档案备注");
  }

  private PrepareTurn.Candidate candidate(String literal) {
    return new PrepareTurn.Candidate(null, null, false, DirectoryQuestion.person(literal), null, List.of(), List.of(), false, null);
  }

  @Test void exactNameOrIdReturnsOnlyTheSamePublicWorkingIdentity() {
    var byName = source.answer(reader, DirectoryQuestion.person("黎小组"));
    var byId = source.answer(reader, DirectoryQuestion.person("QA-042"));
    assertEquals(byName.text(), byId.text());
    assertTrue(byId.text().contains("在职员工黎小组（员工编号 QA-042）"));
    assertTrue(byId.text().contains("生产调度室"));
    assertTrue(byId.text().contains("排程员"));
    assertTrue(byId.text().contains("登记负责的部门：协调一组"));
    for (var hidden : List.of("13800000000", "private@example", "私有档案备注")) assertFalse(byName.text().contains(hidden));
    assertEquals(DirectoryQuestion.person("黎小组"), DirectoryQuestion.fromSourceKey(byName.label().reference().id()));
    assertEquals(byName, resources.resolve(reader, List.of(byName.label().reference())).resources().getFirst());
  }

  @Test void ambiguousVisibleMatchesRequestAnIdAndDoNotMixInUnavailableStaff() {
    editor.ensurePerson("QA-043", "黎小组");
    editor.ensurePerson("SYSTEM", "黎小组");
    editor.ensurePerson("QA-LEFT", "黎小组", profile(EmployeeProfile.EmploymentStatus.LEFT));
    var verifier = new FinalizeTurn(null, null, source, resources);
    var multiple = verifier.verify(reader, candidate("黎小组"));
    assertEquals("NEEDS_INPUT", multiple.issue());
    assertTrue(multiple.text().contains("2 位在职员工"));
    assertTrue(multiple.text().contains("QA-042"));
    assertTrue(multiple.text().contains("QA-043"));
    assertFalse(multiple.text().contains("SYSTEM"));
    assertFalse(multiple.text().contains("QA-LEFT"));
    assertEquals(multiple.references(), resources.authorized(reader, multiple.references()));
    var one = verifier.verify(reader, candidate("QA-043"));
    assertNull(one.issue());
    assertTrue(one.text().contains("QA-043"));
    assertFalse(one.text().contains("QA-042"));
    assertTrue(one.text().contains("当前岗位：未登记"));
    store.startOffboarding("QA-043", clock.instant());
    assertTrue(resources.authorized(reader, multiple.references()).isEmpty());
  }

  @Test void exactMissIsScopedAndIndistinguishableFromProtectedAndFormerEmployees() {
    editor.ensurePerson("SYSTEM", "受保护的人");
    editor.ensurePerson("QA-OLD", "前同事", profile(EmployeeProfile.EmploymentStatus.LEFT));
    var miss = source.answer(reader, DirectoryQuestion.person("未登记的人")).text();
    assertTrue(miss.contains("当前可见"));
    for (var literal : List.of("SYSTEM", "受保护的人", "前同事", "QA-OLD", "黎小", "QA-04", ".*", "li xiao zu")) {
      var answer = source.answer(reader, DirectoryQuestion.person(literal));
      assertEquals(miss, answer.text());
    }
    var negative = source.answer(reader, DirectoryQuestion.person("新同事"));
    editor.ensurePerson("QA-NEW", "新同事");
    assertTrue(resources.authorized(reader, List.of(negative.label().reference())).isEmpty());
    assertThrows(AccessDenied.class, () -> source.answer(new Actor("UNKNOWN"), DirectoryQuestion.person("黎小组")));
  }

  @Test void persistedConversationRechecksTargetVisibilityAndReaderAccessOnReopen() {
    var chats = new AgentConversations(new MongoAgentConversations(db), clock);
    var chat = chats.create(reader.employeeId(), "临时核验");
    var verifier = new FinalizeTurn(null, chats, source, resources);
    var planner = new TurnPlanner(new PrepareTurn(null),
        (actor, prompt, context) -> new TurnIntent.Decision("employee.identity", "黎小组"),
        (actor, kind, name) -> { throw new AssertionError("员工身份由工作通讯录核对"); }, resources, verifier);
    var turns = new GeneralTurns(chats, planner, verifier, clock);
    var plan = turns.prepare(reader, chat.id(), "请核对员工黎小组现在的岗位。", List.of(), 5);
    assertEquals("employee.identity", plan.capability());
    assertTrue(plan.employeeLookups().isEmpty());
    var turn = turns.publish(reader, chat.id(), plan.turnId());
    assertTrue(turn.response().contains("排程员"));
    var reopened = new AgentConversationController(new AgentConversations(new MongoAgentConversations(db), clock),
        Actor::new, null, resources, null);
    var request = new MockHttpServletRequest();
    request.addHeader("Authorization", "Bearer " + reader.employeeId());
    assertEquals(turn.response(), reopened.get(request, chat.id()).turns().getFirst().response());
    protectedAccounts.add("QA-042");
    assertEquals(1, reopened.get(request, chat.id()).hiddenTurns());
    assertTrue(reopened.get(request, chat.id()).turns().isEmpty());
    protectedAccounts.remove("QA-042");
    assertEquals(0, reopened.get(request, chat.id()).hiddenTurns());
    store.startOffboarding(reader.employeeId(), clock.instant());
    assertTrue(reopened.get(request, chat.id()).turns().isEmpty());
    assertThrows(AccessDenied.class, () -> source.answer(reader, DirectoryQuestion.person("QA-042")));
  }

  @Test void phoneticOptionsRemainUnconfirmedAndHistoryChecksBothTheExactMissAndTheCandidate() {
    editor.ensurePerson("QA-ALT", "唐沐");
    var chats = new AgentConversations(new MongoAgentConversations(db), clock);
    var chat = chats.create(reader.employeeId(), "核对姓名");
    var verifier = new FinalizeTurn(null, chats, source, resources);
    var planner = new TurnPlanner(new PrepareTurn(null), (actor, prompt, context) -> new TurnIntent.Decision("employee.identity", "唐木"),
        null, resources, verifier);
    var turns = new GeneralTurns(chats, planner, verifier, clock);
    String prompt = "核一核员工唐木的岗位。";
    var plan = turns.prepare(reader, chat.id(), prompt, List.of(), 5);
    assertEquals(List.of("唐木"), plan.employeeLookups());
    var hint = new DirectoryQuestion.EmployeeHint("唐木", "QA-ALT", "唐沐");
    var first = turns.publish(reader, chat.id(), plan.turnId(), List.of(), List.of(hint));
    assertEquals("employee.identity", first.awaitingCapability());
    assertEquals(prompt, first.prompt());
    assertTrue(first.response().contains("近音候选：唐沐"));
    assertTrue(first.response().contains("请用员工编号确认"));
    assertFalse(first.response().contains("岗位："));
    assertEquals(2, first.references().size());
    var reopen = new AgentConversationController(new AgentConversations(new MongoAgentConversations(db), clock),
        Actor::new, null, resources, null);
    var req = new MockHttpServletRequest();
    req.addHeader("Authorization", "Bearer " + reader.employeeId());
    assertEquals(0, reopen.get(req, chat.id()).hiddenTurns());
    var next = turns.prepare(reader, chat.id(), prompt, List.of(), 5);
    protectedAccounts.add("QA-ALT");
    assertEquals(1, reopen.get(req, chat.id()).hiddenTurns());
    var hidden = turns.publish(reader, chat.id(), next.turnId(), List.of(), List.of(hint));
    assertTrue(hidden.response().contains("没有与该姓名或员工编号完全匹配"));
    assertFalse(hidden.response().contains("唐沐"));
    protectedAccounts.remove("QA-ALT");
    var waiting = turns.prepare(reader, chat.id(), prompt, List.of(), 5);
    editor.ensurePerson("NEW-EXACT", "唐木");
    assertTrue(resources.authorized(reader, first.references()).size() < first.references().size());
    var exact = turns.publish(reader, chat.id(), waiting.turnId(), List.of(), List.of(hint));
    assertTrue(exact.response().contains("NEW-EXACT"));
    assertFalse(exact.response().contains("QA-ALT"));
  }

  @Test void confirmingTheEmployeeNumberReadsTheChosenPersonDirectly() {
    editor.ensurePerson("QA-ALT", "唐沐");
    var chats = new AgentConversations(new MongoAgentConversations(db), clock);
    var chat = chats.create(reader.employeeId(), "确认员工");
    var verifier = new FinalizeTurn(null, chats, source, resources);
    var planner = new TurnPlanner(new PrepareTurn(null), (actor, prompt, ctx) -> {
      assertEquals("核对员工唐木。", prompt);
      return new TurnIntent.Decision("employee.identity", "唐木");
    }, null, resources, verifier);
    var turns = new GeneralTurns(chats, planner, verifier, clock);
    var first = turns.prepare(reader, chat.id(), "核对员工唐木。", List.of(), 5);
    turns.publish(reader, chat.id(), first.turnId(), List.of(), List.of(new DirectoryQuestion.EmployeeHint("唐木", "QA-ALT", "唐沐")));
    var selected = turns.prepare(reader, chat.id(), "QA-ALT", List.of(), 5);
    assertEquals(TurnPlanner.Strategy.LOCAL, selected.strategy());
    assertTrue(selected.employeeLookups().isEmpty());
    var confirmed = turns.publish(reader, chat.id(), selected.turnId());
    assertTrue(confirmed.response().contains("在职员工唐沐"));
    assertNull(confirmed.awaitingCapability());
  }

  @Test void mixedLookupsUseOnlyEmployeeHintsBoundToEachOriginalClause() {
    editor.ensurePerson("QA-ALT", "唐沐");
    String one = "核对员工唐木", two = "另外请查员工黎小组的岗位";
    var chats = new AgentConversations(new MongoAgentConversations(db), clock);
    var chat = chats.create(reader.employeeId(), "隔离复合核对");
    var verifier = new FinalizeTurn(null, chats, source, resources);
    var planner = new TurnPlanner(new PrepareTurn(null), (actor, prompt, context) ->
        new TurnIntent.Decision("facts.batch", "", List.of(new TurnIntent.Step(one, "employee.identity", "唐木"),
            new TurnIntent.Step(two, "employee.identity", "黎小组"))), null, resources, verifier);
    var turns = new GeneralTurns(chats, planner, verifier, clock);
    var plan = turns.prepare(reader, chat.id(), one + "；" + two, List.of(), 5);
    assertEquals(List.of("唐木"), plan.employeeLookups());
    assertThrows(IllegalArgumentException.class, () -> turns.publish(reader, chat.id(), plan.turnId(), List.of(),
        List.of(new DirectoryQuestion.EmployeeHint("黎小组", "QA-ALT", "唐沐"))));
    var saved = turns.publish(reader, chat.id(), plan.turnId(), List.of(), List.of(
        new DirectoryQuestion.EmployeeHint("唐木", "crm-only", "客户同名"),
        new DirectoryQuestion.EmployeeHint("唐木", "QA-042", "过期姓名"),
        new DirectoryQuestion.EmployeeHint("唐木", "QA-ALT", "唐沐")));
    assertEquals(List.of(one, two), saved.parts().stream().map(item -> item.prompt()).toList());
    assertTrue(saved.parts().getFirst().response().contains("近音候选：唐沐"));
    assertFalse(saved.response().contains("客户同名"));
    assertFalse(saved.response().contains("过期姓名"));
    assertTrue(saved.parts().getLast().response().contains("排程员"));
    assertFalse(saved.parts().getLast().response().contains("唐沐"));
  }

  @Test void aChangedJobRemovesThePreviousSourceBeforeDisplayingItAgain() {
    var byName = source.answer(reader, DirectoryQuestion.person("黎小组"));
    editor.updatePosition("planner", "生产计划岗", "home");
    assertTrue(resources.authorized(reader, List.of(byName.label().reference())).isEmpty());
    var fresh = source.answer(reader, DirectoryQuestion.person("黎小组"));
    assertTrue(fresh.text().contains("生产计划岗"));
    assertEquals(fresh, source.resolve(reader, fresh.label().reference().id()));
  }

  @ParameterizedTest @ValueSource(strings = {"CONTRACT_INTAKE", "CONTRACT_FOLLOW_UP"})
  void scopedReadReusesTheAuthorizedCandidateWithoutClassifyingTheQuestionAgain(String scene) {
    editor.ensurePerson("QA-ALT", "唐沐");
    String one = "核对员工唐木", two = "另外请查员工黎小组的岗位";
    var calls = new java.util.concurrent.atomic.AtomicInteger();
    var verifier = new FinalizeTurn(null, null, source, resources);
    var planner = new TurnPlanner(new PrepareTurn(null), (actor, prompt, context) -> {
      calls.incrementAndGet();
      return new TurnIntent.Decision("facts.batch", "", List.of(new TurnIntent.Step(one, "employee.identity", "唐木"),
          new TurnIntent.Step(two, "employee.identity", "黎小组")));
    }, null, resources, verifier);
    var answer = planner.planScoped(reader, one + "；" + two, List.of(), scene, List.of());
    assertEquals("ANSWER", answer.mode());
    assertEquals(2, answer.parts().size());
    assertEquals("唐木", answer.parts().getFirst().employeeLiteral());
    assertNull(answer.parts().getLast().employeeLiteral());
    assertTrue(answer.parts().getLast().reply().contains("排程员"));
    var hint = new DirectoryQuestion.EmployeeHint("唐木", "QA-ALT", "唐沐");
    var localized = planner.scopedEmployee(reader, "唐木", List.of(hint));
    assertTrue(localized.reply().contains("近音候选：唐沐"));
    assertTrue(localized.parts().isEmpty());
    assertEquals(2, localized.references().size());
    assertThrows(IllegalArgumentException.class, () -> planner.scopedEmployee(reader, "黎小组", List.of(hint)));
    protectedAccounts.add("QA-ALT");
    var missing = planner.scopedEmployee(reader, "唐木", List.of(hint));
    assertFalse(missing.reply().contains("唐沐"));
    assertTrue(missing.reply().contains("当前可见"));
    assertEquals(answer.parts().getFirst().references(), missing.references());
    assertFalse(resources.authorized(reader, localized.references()).containsAll(localized.references()));
    editor.ensurePerson("NEW-EXACT", "唐木");
    var current = planner.scopedEmployee(reader, "唐木", List.of(hint));
    assertTrue(current.reply().contains("NEW-EXACT"));
    assertEquals(1, calls.get());
  }
}
