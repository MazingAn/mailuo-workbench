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
    var directory = new WorkplaceDirectory(store, () -> Set.copyOf(protectedAccounts), clock);
    source = new DirectoryAnswerSource(directory);
    var employee = new ResourceContextConfiguration().employeeResourceProvider(directory, tools.jackson.databind.json.JsonMapper.builder().build());
    resources = new ResourceContexts(List.of(source, employee), clock);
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

  private GeneralTurns reopenTurns(TurnIntent.Interpreter interpreter) {
    var chats = new AgentConversations(new MongoAgentConversations(db), clock);
    var verifier = new FinalizeTurn(null, chats, source, resources);
    return new GeneralTurns(chats, new TurnPlanner(new PrepareTurn(null), interpreter, null, resources, verifier), verifier, clock);
  }

  private String startNumericChoice() {
    editor.ensurePerson("10", "王臣");
    editor.ensurePerson("11", "其他人");
    var chats = new AgentConversations(new MongoAgentConversations(db), clock);
    var chat = chats.create(reader.employeeId(), "多轮员工核对");
    var turns = reopenTurns((actor, prompt, context) -> new TurnIntent.Decision("employee.identity", "王晨"));
    var first = turns.prepare(reader, chat.id(), "查一下员工王晨的工作岗位", List.of(), 5);
    var saved = turns.publish(reader, chat.id(), first.turnId(), List.of(), List.of(new DirectoryQuestion.EmployeeHint("王晨", "10", "王臣")));
    assertEquals("employee.identity", saved.awaitingCapability());
    return chat.id();
  }

  private GeneralTurns localFollowups() {
    return reopenTurns((actor, prompt, context) -> { throw new AssertionError("已提供候选的确认应由工作站核对：" + prompt); });
  }

  @Test void unclearReplyAndReopenKeepOnlyTheOfferedEmployeeUntilNumberIsConfirmed() {
    var chat = startNumericChoice();
    var turns = localFollowups();
    for (var reply : List.of("查的是员工编号是的王晨。", "11")) {
      var ask = turns.prepare(reader, chat, reply, List.of(), 5);
      var waiting = turns.publish(reader, chat, ask.turnId());
      assertEquals("employee.identity", waiting.awaitingCapability());
      assertTrue(waiting.response().contains("10"));
      assertFalse(waiting.response().contains("其他人"));
      assertEquals(2, waiting.references().size());
      turns = localFollowups(); // New planner and store objects simulate reopening the persisted conversation.
    }
    var select = turns.prepare(reader, chat, "10", List.of(), 5);
    var result = turns.publish(reader, chat, select.turnId());
    assertTrue(result.response().contains("在职员工王臣（员工编号 10）"));
    assertNull(result.awaitingCapability());
  }

  @Test void visibilityChangeBetweenConfirmationAndPublicationClosesTheSelection() {
    var chat = startNumericChoice();
    var turns = localFollowups();
    var select = turns.prepare(reader, chat, "员工编号是 10。", List.of(), 5);
    protectedAccounts.add("10");
    var result = turns.publish(reader, chat, select.turnId());
    assertFalse(result.response().contains("王臣"));
    assertNull(result.awaitingCapability());
    assertTrue(result.references().isEmpty());
    protectedAccounts.remove("10");
    assertTrue(localFollowups().pendingInput(reader, chat).isEmpty());
  }

  @Test void simultaneousPreparedRepliesCannotRestoreTheChoiceAfterCancellation() {
    var chat = startNumericChoice();
    var turns = localFollowups();
    var stale = turns.prepare(reader, chat, "10", List.of(), 5);
    var cancel = turns.prepare(reader, chat, "取消", List.of(), 5);
    var saved = turns.publish(reader, chat, cancel.turnId());
    assertEquals(saved, turns.publish(reader, chat, cancel.turnId()));
    assertThrows(IllegalStateException.class, () -> turns.publish(reader, chat, stale.turnId()));
  }

  @Test void desktopMaySelectClarifyOrCancelWithoutRewritingTheUsersWords() {
    String chat = startNumericChoice();
    var turns = localFollowups();
    var initial = turns.pendingInput(reader, chat).orElseThrow();
    assertEquals("王晨", initial.requestedSubject());
    String unclear = "你再把能够核对的选项说一遍";
    var clarify = turns.prepare(reader, chat, unclear, List.of(), 6, List.of(), initial.turnId(), null, GeneralTurns.PendingAction.CLARIFY);
    var asked = turns.publish(reader, chat, clarify.turnId());
    assertEquals(unclear, asked.prompt());
    assertEquals("employee.identity", asked.awaitingCapability());
    String choice = "我选工号10";
    var select = turns.prepare(reader, chat, choice, List.of(), 6, List.of(), asked.id(), "10", null);
    var answer = turns.publish(reader, chat, select.turnId());
    assertTrue(answer.response().contains("在职员工王臣"));
    assertEquals(choice, answer.prompt());
    String next = startNumericChoice();
    var pending = turns.pendingInput(reader, next).orElseThrow();
    var cancel = turns.prepare(reader, next, "先放一放，我暂时不找人了", List.of(), 6, List.of(),
        pending.turnId(), null, GeneralTurns.PendingAction.CANCEL);
    assertNull(turns.publish(reader, next, cancel.turnId()).awaitingCapability());
    assertTrue(turns.pendingInput(reader, next).isEmpty());
  }

  @Test void pendingInputHttpReturnsVerifiedOptionsAndRejectsStaleOrUnlistedClicks() throws Exception {
    var chat = startNumericChoice();
    var turns = localFollowups();
    var controller = new mailuo.workbench.bootstrap.http.GeneralTurnController(Actor::new, turns);
    var http = org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(controller)
        .setControllerAdvice(new mailuo.workbench.bootstrap.http.WorkstationErrors()).build();
    var base = "/api/v1/agent/conversations/" + chat;
    var token = "Bearer " + reader.employeeId();
    var get = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(base + "/pending-input");
    var response = http.perform(get.header("Authorization", token)).andReturn().getResponse();
    assertEquals(200, response.getStatus());
    var json = tools.jackson.databind.json.JsonMapper.builder().build();
    var pending = json.readTree(response.getContentAsByteArray());
    assertEquals("employee.identity", pending.get("capability").asString());
    assertEquals("王臣", pending.get("choices").get(0).get("label").asString());
    assertEquals("10", pending.get("choices").get(0).get("value").asString());
    String previous = pending.get("turnId").asString();
    assertEquals(404, http.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(base + "/pending-input")
        .header("Authorization", "Bearer other")).andReturn().getResponse().getStatus());
    protectedAccounts.add("10");
    assertEquals(204, http.perform(get).andReturn().getResponse().getStatus());
    protectedAccounts.remove("10");
    var api = new org.springframework.mock.web.MockHttpServletRequest();
    api.addHeader("Authorization", token);
    assertThrows(IllegalStateException.class, () -> controller.prepare(api, chat,
        new mailuo.workbench.bootstrap.http.GeneralTurnController.Input("11", List.of(), 5, List.of(), previous)));
    var valid = controller.prepare(api, chat,
        new mailuo.workbench.bootstrap.http.GeneralTurnController.Input("10", List.of(), 5, List.of(), previous));
    assertTrue(controller.publish(api, chat, valid.turnId(), null).response().contains("在职员工王臣"));
    assertEquals(204, http.perform(get).andReturn().getResponse().getStatus());
    var expired = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(base + "/general-turn/prepare")
        .header("Authorization", token).contentType("application/json")
        .content(json.writeValueAsBytes(Map.of("prompt", "10", "protocol", 5, "expectedPreviousTurnId", previous)));
    assertEquals(409, http.perform(expired).andReturn().getResponse().getStatus());
  }

  @Test void reopenedLegacyChatRecoversAcrossUnsourcedRepliesButNeverAcrossAnotherTask() {
    var chat = startNumericChoice();
    var chats = new AgentConversations(new MongoAgentConversations(db), clock);
    chats.append(reader.employeeId(), chat, UUID.randomUUID().toString(), null, "查的是员工编号是的王晨。",
        "请具体提供要核对的员工编号。", null);
    var tail = chats.append(reader.employeeId(), chat, UUID.randomUUID().toString(), null, "10", "你想了解什么？", null);
    var turns = localFollowups();
    assertEquals(tail.id(), turns.pendingInput(reader, chat).orElseThrow().turnId());
    var retry = turns.prepare(reader, chat, "10", List.of(), 5);
    assertTrue(turns.publish(reader, chat, retry.turnId()).response().contains("在职员工王臣"));
    var changed = startNumericChoice();
    chats.append(reader.employeeId(), changed, UUID.randomUUID().toString(), null, "讲个故事", "很久以前……", "legacy-model");
    var fresh = reopenTurns((actor, prompt, context) -> new TurnIntent.Decision("conversation.general", ""));
    assertNotEquals("employee.identity", fresh.prepare(reader, changed, "10", List.of(), 5).capability());
  }

  @Test void exactHomonymChoiceRequiresAnIdFromTheDisplayedGroup() {
    editor.ensurePerson("11", "其他人");
    editor.ensurePerson("10", "黎小组");
    var chats = new AgentConversations(new MongoAgentConversations(db), clock);
    var chat = chats.create(reader.employeeId(), "同名核对");
    var turns = reopenTurns((actor, prompt, context) -> new TurnIntent.Decision("employee.identity", "黎小组"));
    var lookup = turns.prepare(reader, chat.id(), "核对员工黎小组", List.of(), 5);
    assertEquals("employee.identity", turns.publish(reader, chat.id(), lookup.turnId()).awaitingCapability());
    assertEquals(Set.of("10", "QA-042"), turns.pendingInput(reader, chat.id()).orElseThrow().choices().stream()
        .map(GeneralTurns.Choice::value).collect(java.util.stream.Collectors.toSet()));
    var unmatched = turns.prepare(reader, chat.id(), "11", List.of(), 5);
    var waiting = turns.publish(reader, chat.id(), unmatched.turnId());
    assertEquals("employee.identity", waiting.awaitingCapability());
    assertFalse(waiting.response().contains("其他人"));
    var select = turns.prepare(reader, chat.id(), "员工编号 QA-042", List.of(), 5);
    assertTrue(turns.publish(reader, chat.id(), select.turnId()).response().contains("生产调度室"));
  }

  @ParameterizedTest @ValueSource(strings = {"取消", "公司有多少员工？"})
  void cancellationOrAnotherTopicEndsTheCandidateChoice(String change) {
    var chat = startNumericChoice();
    var turns = localFollowups();
    var next = turns.prepare(reader, chat, change, List.of(), 5);
    assertNull(turns.publish(reader, chat, next.turnId()).awaitingCapability());
    var another = reopenTurns((actor, prompt, context) -> {
      assertNotEquals("employee.identity", context.previousCapability());
      return new TurnIntent.Decision("conversation.general", "");
    });
    assertNotEquals("employee.identity", another.prepare(reader, chat, "10", List.of(), 5).capability());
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

  @Test void selfFollowsTheRequestActorAndPreviousRequiresOneVerifiedEmployeeFromThisChat() {
    editor.ensurePerson("ID-COLLISION", reader.employeeId());
    var chats = new AgentConversations(new MongoAgentConversations(db),clock);
    var chat = chats.create(reader.employeeId(),"会话对象");
    var verifier = new FinalizeTurn(null,chats,source,resources);
    var choice = new java.util.concurrent.atomic.AtomicReference<>(TurnIntent.TargetSource.SELF);
    var planner = new TurnPlanner(new PrepareTurn(null),(a,p,c) ->
        new TurnIntent.Decision("employee.identity","",List.of(),null,null,null,null,null,null,
          new TurnIntent.Target(choice.get(),"EMPLOYEE")),null,resources,verifier);
    var turns = new GeneralTurns(chats,planner,verifier,clock);
    String selfQuestion = "你知道我是谁吗？";
    var plan=turns.prepare(reader,chat.id(),selfQuestion,List.of(),5);
    var self=turns.publish(reader,chat.id(),plan.turnId());
    assertTrue(self.response().contains("在职员工核对员工（员工编号 EMP-R）"));
    assertFalse(self.response().contains("ID-COLLISION"));
    assertEquals(1,self.references().size());
    choice.set(TurnIntent.TargetSource.CURRENT);
    var selectedRef = new mailuo.workbench.ai.conversation.api.ResourceContext.Ref("EMPLOYEE","QA-042");
    var explicit = turns.prepare(reader,chat.id(),"核对选中的这位",List.of(selectedRef),5);
    assertTrue(turns.publish(reader,chat.id(),explicit.turnId()).response().contains("在职员工黎小组"));
    choice.set(TurnIntent.TargetSource.SELF);
    turns.publish(reader,chat.id(),turns.prepare(reader,chat.id(),selfQuestion,List.of(),5).turnId());
    for (String scene:List.of("CONTRACT_INTAKE","CONTRACT_FOLLOW_UP")) {
      var scoped=planner.planScoped(new Actor("QA-042"),selfQuestion,List.of(),scene,List.of());
      assertTrue(scoped.reply().contains("在职员工黎小组"));
      assertFalse(scoped.reply().contains("EMP-R"));
    }
    choice.set(TurnIntent.TargetSource.PREVIOUS);
    chats.append(reader.employeeId(),chat.id(),UUID.randomUUID().toString(),null,"谢谢","不客气","desktop");
    var next=turns.prepare(reader,chat.id(),"再核实刚才那一位",List.of(),5);
    assertTrue(turns.publish(reader,chat.id(),next.turnId()).response().contains("EMP-R"));
    var fresh=chats.create(reader.employeeId(),"新会话");
    var none=turns.prepare(reader,fresh.id(),"再核实刚才那一位",List.of(),5);
    assertTrue(turns.publish(reader,fresh.id(),none.turnId()).references().isEmpty());
    var pendingChat=startNumericChoice();
    var unconfirmed=turns.prepare(reader,pendingChat,"他在哪个岗位",List.of(),5);
    assertTrue(turns.publish(reader,pendingChat,unconfirmed.turnId()).references().isEmpty());
    var blocked=turns.prepare(reader,chat.id(),"再核实刚才那一位",List.of(),5);
    protectedAccounts.add(reader.employeeId());
    assertTrue(turns.publish(reader,chat.id(),blocked.turnId()).references().isEmpty());
  }

  @ParameterizedTest @ValueSource(strings = {"CONTRACT_INTAKE", "CONTRACT_FOLLOW_UP"})
  void contractEmployeeFollowupUsesOnlyThisReadersLastVerifiedSelection(String scene) {
    editor.ensurePerson("10", "王臣", profile(EmployeeProfile.EmploymentStatus.ACTIVE));
    editor.ensurePerson("19", "王沉", profile(EmployeeProfile.EmploymentStatus.ACTIVE));
    var calls = new java.util.concurrent.atomic.AtomicInteger();
    var planner = new TurnPlanner(new PrepareTurn(null), (actor, prompt, context) -> {
      calls.incrementAndGet();
      return new TurnIntent.Decision("employee.identity", "王晨");
    }, null, resources, new FinalizeTurn(null, null, source, resources));
    var configuration = new AgentConversationConfiguration();
    byte[] testKey = new byte[32];
    String workstationKey = Base64.getEncoder().encodeToString(testKey);
    var turns = configuration.scopedTurns(planner, workstationKey);
    var scope = new ScopedTurns.Scope(reader, scene, "sample", true);
    var asked = turns.plan(scope, "你知道王晨是谁吗", List.of(), List.of(), null);
    assertEquals("王晨", asked.parts().getFirst().employeeLiteral());
    var listed = turns.employee(scope, "王晨", List.of(
        new DirectoryQuestion.EmployeeHint("王晨", "19", "王沉"),
        new DirectoryQuestion.EmployeeHint("王晨", "10", "王臣")));
    assertNotNull(listed.employeeContinuation());
    int before = calls.get();
    var repeated = turns.plan(scope, "查的是员工编号是的王晨", List.of(), listed.references(), listed.employeeContinuation());
    assertNotNull(repeated.employeeContinuation(), repeated.reply());
    assertEquals(listed.employeeContinuation().references(), repeated.employeeContinuation().references());
    var selected = turns.plan(scope, "10", List.of(), repeated.references(), repeated.employeeContinuation());
    assertTrue(selected.reply().contains("王臣（员工编号 10）"), selected.reply());
    assertNull(selected.employeeContinuation());
    assertEquals(before, calls.get());

    var pending = repeated.employeeContinuation();
    var restarted = new AgentConversationConfiguration().scopedTurns(planner, workstationKey);
    assertEquals(turns.pendingInput(scope, pending), restarted.pendingInput(scope, pending));
    assertEquals(selected.reply(), restarted.plan(scope, "10", List.of(), repeated.references(), pending).reply());
    testKey[0] = 1;
    var otherWorkstation = configuration.scopedTurns(planner, Base64.getEncoder().encodeToString(testKey));
    assertNull(otherWorkstation.pendingInput(scope, pending));
    assertTrue(otherWorkstation.plan(scope, "10", List.of(), repeated.references(), pending).reply().contains("已失效"));
    for (var other : List.of(new ScopedTurns.Scope(new Actor("other"), scene, "sample", true),
        new ScopedTurns.Scope(reader, scene, "another", true), new ScopedTurns.Scope(reader, scene, "sample", false),
        new ScopedTurns.Scope(reader, scene.equals("CONTRACT_INTAKE") ? "CONTRACT_FOLLOW_UP" : "CONTRACT_INTAKE", "sample", true))) {
      var rejected = turns.plan(other, "10", List.of(), repeated.references(), pending);
      assertTrue(rejected.reply().contains("已失效"));
      assertTrue(rejected.references().isEmpty());
    }
    var reopened = turns.pendingInput(scope, pending);
    assertEquals(List.of("19","10"), reopened.choices().stream().map(GeneralTurns.Choice::value).toList());
    var clicked = new ScopedTurns.Selection(reopened.turnId(), "10", ScopedTurns.Action.SELECT);
    var unclear = new ScopedTurns.Selection(reopened.turnId(),null, ScopedTurns.Action.CLARIFY);
    assertNotNull(turns.plan(scope,"我问的是刚才的",List.of(),repeated.references(),pending,unclear).employeeContinuation());
    var cancel = new ScopedTurns.Selection(reopened.turnId(),null,ScopedTurns.Action.CANCEL);
    assertNull(turns.plan(scope,"暂时不核对",List.of(),repeated.references(),pending,cancel).employeeContinuation());
    assertEquals(selected.reply(), turns.plan(scope, "我选编号10", List.of(), repeated.references(), pending, clicked).reply());
    assertThrows(IllegalStateException.class, () -> turns.plan(scope, "10", List.of(), repeated.references(), listed.employeeContinuation(), clicked));
    var reordered = new ScopedTurns.EmployeeContinuation(pending.references().reversed(), pending.signature(), pending.turnId());
    assertTrue(turns.plan(scope, "10", List.of(), repeated.references(), reordered).reply().contains("已失效"));
    protectedAccounts.add("10");
    assertNull(restarted.pendingInput(scope, pending));
    assertNull(turns.pendingInput(scope, pending));
    var revoked = turns.plan(scope, "10", List.of(), repeated.references(), pending);
    assertFalse(revoked.reply().contains("王臣"), revoked.reply());
    assertNull(revoked.employeeContinuation());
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
