package mailuo.workbench.business.contracts.application;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import com.mongodb.client.MongoClients;
import com.mongodb.client.model.IndexOptions;
import org.bson.Document;
import mailuo.workbench.business.contracts.adapter.out.mongo.MongoContractRegister;
import mailuo.workbench.business.contracts.adapter.out.mongo.MongoContractFollowUps;
import mailuo.workbench.business.contracts.api.ContractFile.Material;
import mailuo.workbench.business.contracts.api.ContractFile.State;
import mailuo.workbench.business.contracts.api.ContractFollowUp.*;
import mailuo.workbench.business.contracts.api.ContractIntake.Clause;
import mailuo.workbench.business.contracts.api.ContractIntake.Details;
import mailuo.workbench.business.contracts.api.ContractIntake.TextBatch;
import mailuo.workbench.business.contracts.api.ContractLifecycle;
import mailuo.workbench.business.contracts.api.ContractPermissions;
import mailuo.workbench.business.contracts.api.ContractRecord;
import mailuo.workbench.business.contracts.application.ContractFollowUps.Assignee;
import mailuo.workbench.business.crm.api.CrmPositionAccess;
import mailuo.workbench.business.contracts.port.out.ContractFollowUpStore;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.ResourceAccess;
import mailuo.workbench.platform.identity.api.AccessDenied;
import mailuo.workbench.platform.task.adapter.out.mongo.MongoWorkTasks;
import mailuo.workbench.platform.task.application.WorkTasks;
import mailuo.workbench.platform.task.domain.WorkTask;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

class ContractFollowUpTests {
  private static final ZoneId CHINA = ZoneId.of("Asia/Shanghai");

  @Test
  void shortcutRequiresOneMilestoneAndASupportedRelativeRule() {
    var first = new Clause("一期验收", "2026-11-01", "第一条");
    var second = new Clause("二期验收", "2026-11-10", "第二条");
    var payment = new Clause("验收款", "验收合格后15天内", "第三条");
    assertEquals(first, ContractTimeline.uniquePrerequisite(payment, List.of(first), null));
    assertNull(ContractTimeline.uniquePrerequisite(payment, List.of(first, second), null));
    assertNull(ContractTimeline.uniquePrerequisite(payment, List.of(), null));
    assertNull(ContractTimeline.uniquePrerequisite(new Clause("验收款", "验收后15个工作日", "第四条"), List.of(first), null));
    assertNull(ContractTimeline.uniquePrerequisite(new Clause("尾款", "2027-01-15", "第五条"), List.of(first), null));
  }

  @Test
  void capturesPartyNamesWithSameLineAndSignatureBlock() {
    var text = """
        [第1页] 甲方（采购单位）：示例研究院；乙方：供应商
        [第1页] 甲方应于验收后付款。
        [第5页] 甲方：
        [第5页] 示例院
        [第5页] 乙方：另一单位
        """;
    assertEquals(List.of("示例研究院", "示例院"), ContractPartyNames.extract(List.of(new TextBatch("第1页", "第5页", text))));
  }

  @Test
  void aClosedAgreementKeepsClosureEvidenceAndDoesNotFabricatePayment() {
    var contract = state(ContractLifecycle.Status.COMPLETED);
    var nodes = ContractFollowUps.nodes(contract, Map.of(), LocalDate.parse("2026-11-21"));
    var closure = nodes.stream().filter(node -> Kind.CLOSURE == node.kind()).findFirst().orElseThrow();
    assertEquals("第5页：双方确认本合同已履行完毕", closure.actualSource());
    assertEquals("2026-11-17", closure.actualOn());
    var payment = nodes.stream().filter(node -> Kind.PAYMENT == node.kind()).findFirst().orElseThrow();
    assertNull(payment.actualOn());
    assertEquals("EVIDENCE_NEEDED", payment.state().name());
  }

  @Test
  void dispatchIsIdempotentAndRepeatsOnlyForAnUnresolvedNodeAfterThePriorTodoIsClosed() {
    var store = new Store(state(ContractLifecycle.Status.IN_PROGRESS));
    var tasks = new Tasks();
    run(store, tasks, "2026-11-18");
    assertEquals(0, tasks.open.size());
    run(store, tasks, "2026-11-21");
    assertEquals(1, tasks.open.size());
    assertEquals("finance", tasks.assignee.employee());
    run(store, tasks, "2026-11-21");
    assertEquals(1, tasks.open.size());
    String first = tasks.open.iterator().next();
    run(store, tasks, "2026-11-29");
    assertEquals(Set.of(first), tasks.open);
    tasks.resolve(first);
    run(store, tasks, "2026-11-29");
    assertEquals(1, tasks.open.size());
    assertFalse(tasks.open.contains(first));
    store.contract = state(ContractLifecycle.Status.COMPLETED);
    tasks.open.clear();
    run(store, tasks, "2026-12-08");
    assertEquals(1, tasks.open.size());
    assertEquals("补齐合同履约凭证", tasks.title);
  }

  @Test
  void aDismissedReminderStaysQuietUntilTheConfirmedDeadlineChanges() {
    var store = new Store(state(ContractLifecycle.Status.IN_PROGRESS));
    var tasks = new Tasks();
    run(store, tasks, "2026-11-21");
    var entry = store.links.entrySet().iterator().next();
    String nodeId = entry.getKey();
    String first = entry.getValue().taskId();
    tasks.open.remove(first);
    tasks.dismissed.add(first);
    run(store, tasks, "2026-12-21");
    assertTrue(tasks.open.isEmpty());
    assertEquals(first, store.links.get(nodeId).taskId());

    store.plans.put(nodeId, new Planned("2027-02-11", "业务确认新计划"));
    run(store, tasks, "2027-02-09");
    String changed = store.links.get(nodeId).taskId();
    assertNotEquals(first, changed);
    assertEquals(Set.of(changed), tasks.open);
    store.plans.put(nodeId, new Planned("2027-05-11", "再次延期"));
    run(store, tasks, "2027-02-10");
    assertTrue(tasks.open.isEmpty());
    run(store, tasks, "2027-05-11");
    assertEquals(Set.of(store.links.get(nodeId).taskId()), tasks.open);
  }

  @Test
  void oldStatusReminderClosesWhenTheNodeDisappears() {
    var store = new Store(state(ContractLifecycle.Status.UNRECORDED));
    var tasks = new Tasks();
    run(store, tasks, "2026-11-10");
    String old = store.links.get("status").taskId();
    assertEquals(Set.of(old), tasks.open);
    store.contract = state(ContractLifecycle.Status.IN_PROGRESS);
    run(store, tasks, "2026-11-10");
    assertTrue(tasks.open.isEmpty());
  }

  @Test
  void paymentBasedOnPlannedAcceptanceWaitsUnlessTheOperatorExplicitlySchedulesIt() {
    var details = new Details("样例", List.of(new Clause("设备验收", "2026-11-10", "第一条")),
        List.of(new Clause("验收款", "验收后3天内", "第二条")), null, "operator");
    var contract = state(ContractLifecycle.Status.IN_PROGRESS, details);
    var store = new Store(contract);
    var tasks = new Tasks();
    var day = "2026-11-15";
    var payment = ContractFollowUps.nodes(contract, Map.of(), LocalDate.parse(day)).stream()
        .filter(node -> node.kind() == Kind.PAYMENT).findFirst().orElseThrow();
    assertEquals("2026-11-13", payment.plannedOn());
    run(store, tasks, day);
    assertEquals(1, tasks.open.size());
    assertFalse(store.links.containsKey(payment.id()));
    store.plans.put(payment.id(), new Planned(payment.plannedOn(), "双方明确约定该日联系财务"));
    run(store, tasks, day);
    assertEquals(2, tasks.open.size());
    assertTrue(tasks.open.contains(store.links.get(payment.id()).taskId()));
  }

  @Test
  @EnabledIfEnvironmentVariable(named = "MAILUO_DIRECTORY_TEST_MONGO", matches = ".+")
  void retainsDateEvidenceAndTaskLinkWhenTheRepositoryIsReopened() {
    try (var client = MongoClients.create(System.getenv("MAILUO_DIRECTORY_TEST_MONGO"))) {
      var db = client.getDatabase("mailuo_qa_follow_up_" + UUID.randomUUID().toString().replace("-", ""));
      try {
        var register = new MongoContractRegister(db);
        var contract = state(ContractLifecycle.Status.COMPLETED);
        register.registerIntake(contract.record(), contract.organizationId(), contract.draft(), contract.lifecycle());
        var store = new MongoContractFollowUps(db, register);
        assertEquals(1, store.activeAfter("", 100).size());
        var payment = ContractFollowUps.nodes(contract, Map.of(), LocalDate.parse("2026-11-21")).getFirst();
        store.recordActual(contract.record().id(), payment.id(), new Actual("2026-11-20", "银行回单 QA-60"),
            "operator", Instant.parse("2026-11-21T05:00:00Z"), payment.version());
        store.linkTask(contract.record().id(), payment.id(), new ContractFollowUpStore.TaskLink("qa-reminder", "closure-evidence-review"));
        var reopened = new MongoContractFollowUps(db, new MongoContractRegister(db));
        assertEquals("银行回单 QA-60", reopened.dates(contract.record().id()).get(payment.id()).actual().evidence());
        assertEquals(contract.record().id(), reopened.contractForTask("qa-reminder").orElseThrow());
      } finally { db.drop(); }
    }
  }

  @Test
  @EnabledIfEnvironmentVariable(named = "MAILUO_DIRECTORY_TEST_MONGO", matches = ".+")
  void concurrentDateEditsAndLostRepliesProtectEvidenceInTheOriginalNodeDocument() throws Exception {
    try (var client = MongoClients.create(System.getenv("MAILUO_DIRECTORY_TEST_MONGO"));
         var workers = Executors.newVirtualThreadPerTaskExecutor()) {
      var db = client.getDatabase("mailuo_qa_follow_up_dates_" + UUID.randomUUID().toString().replace("-", ""));
      try {
        var store = new MongoContractFollowUps(db, new MongoContractRegister(db));
        var at = Instant.parse("2026-11-27T10:00:00Z");
        var input = new Planned("2026-11-28", "双方确认排期", 0L, "plan-1");
        Callable<Boolean> request = () -> store.recordPlan("c", "n", input, "author", at, 0, true);
        var requests = workers.invokeAll(List.of(request, request, request));
        int changed = 0;
        for (var reply : requests) if (reply.get()) changed++;
        assertEquals(1, changed);
        var alternatives = List.of(new Actual("2026-11-25", "验收记录一"), new Actual("2026-11-26", "验收记录二"));
        var results = workers.invokeAll(alternatives.stream().<Callable<Boolean>>map(actual -> () -> {
          try { return store.recordActual("c", "n", actual, "author", at, 1); }
          catch (IllegalStateException stale) { return false; }
        }).toList());
        assertNotEquals(results.getFirst().get(), results.getLast().get());
        var latest = store.dates("c").get("n");
        assertEquals(2, latest.version());
        assertFalse(store.recordActual("c", "n", latest.actual(), "author", at, 2));
        assertFalse(store.recordPlan("c", "n", input, "author", at, 2, false));
        assertThrows(IllegalStateException.class, () -> store.recordPlan("c", "n", input, "other", at, 2, true));
        assertThrows(IllegalStateException.class, () -> store.recordActual("c", "n",
            new Actual("2026-11-26", "不同指令", 0L, "plan-1"), "author", at, 2));
        assertThrows(IllegalStateException.class, () -> store.recordActual("c", "n",
            new Actual("2026-11-24", "陈旧表单", 1L, "actual-2"), "author", at, 2));
        var rows = db.getCollection("contract_follow_up_actuals");
        assertEquals(2, rows.find(new Document("_id", "c:n")).first().getList("history", Document.class).size());

        var original = new Document("actualOn", "2026-11-20").append("evidence", "旧版回单")
            .append("employeeId", "owner").append("recordedAt", java.util.Date.from(at));
        rows.insertOne(new Document("_id", "c:legacy").append("contractId", "c").append("nodeId", "legacy")
            .append("actualOn", "2026-11-20").append("evidence", "旧版回单").append("history", List.of(original)));
        var json = tools.jackson.databind.json.JsonMapper.builder().build();
        var legacy = json.readValue("{\"actualOn\":\"2026-11-20\",\"evidence\":\"旧版回单\"}", Actual.class);
        assertEquals(0, store.dates("c").get("legacy").version());
        assertFalse(store.recordActual("c", "legacy", legacy, "owner", at, 0));
        assertTrue(store.recordActual("c", "legacy", new Actual("2026-11-21", "更正回单"), "owner", at, 0));
        var history = rows.find(new Document("_id", "c:legacy")).first().getList("history", Document.class);
        assertEquals(List.of(original, history.getLast()), history);
        assertEquals(1, store.dates("c").get("legacy").version());
      } finally { db.drop(); }
    }
  }

  @Test
  @EnabledIfEnvironmentVariable(named = "MAILUO_DIRECTORY_TEST_MONGO", matches = ".+")
  void acceptingOneRegisteredNodeSavesEvidenceReplansDeadlinesAndClosesTheResolvedTodos() {
    var today = LocalDate.parse("2026-11-22");
    var clock = Clock.fixed(today.atStartOfDay(CHINA).toInstant(), CHINA);
    var author = new Actor("operator");
    var maintainer = new Actor("maintainer");
    var finance = new Actor("finance");
    var deleteOnly = new Actor("delete-only");
    var positions = new CrmPositionAccess() {
      public Set<String> readableOrganizations(Actor actor) {
        return author.equals(actor) || maintainer.equals(actor) ? Set.of("department") : Set.of();
      }
      public boolean canRead(Actor actor, String organization) { return readableOrganizations(actor).contains(organization); }
      public boolean canMaintain(Actor actor, String organization) { return canRead(actor, organization); }
      public void requireMaintain(Actor actor, String organization) { assertTrue(canMaintain(actor, organization)); }
    };
    var access = new ResourceAccess() {
      public boolean permits(Actor actor, String action, String organization, String person) {
        if (finance.equals(actor)) return ContractPermissions.FINANCE.equals(action) && "department".equals(organization);
        if (deleteOnly.equals(actor)) return ContractPermissions.DELETE.equals(action) && "department".equals(organization);
        return positions.canMaintain(actor, organization) && (author.equals(actor) || !ContractPermissions.DELETE.equals(action));
      }
      public void require(Actor actor, String action, String organization, String person) { assertTrue(permits(actor, action, organization, person)); }
    };
    try (var client = MongoClients.create(System.getenv("MAILUO_DIRECTORY_TEST_MONGO"))) {
      var db = client.getDatabase("mailuo_qa_follow_up_flow_" + UUID.randomUUID().toString().replace("-", ""));
      try {
        var ledger = db.getCollection("contract_register");
        ledger.createIndex(new Document("number", 1), new IndexOptions().unique(true));
        var register = new MongoContractRegister(db);
        var store = new MongoContractFollowUps(db, register);
        var reminders = new MongoWorkTasks(db);
        var work = new WorkTasks(reminders, null, clock, null);
        var tasks = new ContractFollowUps.Tasks() {
          public Assignee assignee(State contract, Node node) { return new Assignee(author.employeeId(), "department"); }
          public boolean isOpen(String id) { return work.reminderOpen(id); }
          public boolean dismissed(String id) { return work.reminderDismissed(id); }
          public boolean isOwner(String id, String employee) { return work.ownsTask(id, employee); }
          public void resolve(String id) { work.resolveBusinessReminder(id); }
          public void ensure(String id, String title, Assignee assignee) {
            if (reminders.find(id).isEmpty()) reminders.create(WorkTask.create(id, title, null, "system:work-reminder",
                assignee.employee(), assignee.organization(), clock.instant()));
          }
        };
        var management = new ContractManagement(register, null, positions, access,
            (actor, labels) -> author.equals(actor) || finance.equals(actor) && labels.equals(ContractPermissions.BUSINESS_PART.labels()), null, null);
        var lifecycle = ContractLifecycle.Snapshot.register(new ContractLifecycle.Initial("2021-06-08",
            ContractLifecycle.Status.IN_PROGRESS, null, null), author.employeeId(), clock.instant());
        var details = new Details("样例", List.of(
            new Clause("系统交付", "2021-12-08", "第4页", null, "2021-12-08", "交付确认单 QA-1"),
            new Clause("验收", "交付后15个工作日内", "第7页"),
            new Clause("质保到期", "验收合格后6年", "第8页", "2028-03-01", null, null)),
            List.of(new Clause("验收款 · 65%", "验收合格后15天内", "第5页", "2022-03-16", null, null),
                new Clause("质保金 · 5%", "验收合格满一年", "第5页")), null, author.employeeId());
        var record = new ContractRecord("registered-qa", "QA-REG", "测试合同", "demo", 1);
        register.registerIntake(record, "department", new Material(1, "123456.78", "CNY", "第二条", "内部研发技术内容", "第三条", null, null,
            lifecycle.signedOn(), details), lifecycle);
        var registered = register.state(record.id()).orElseThrow();
        var published = new Material(0, "100000.00", "CNY", "已发布第二条", "已发布技术内容", "第三条", null, null,
            lifecycle.signedOn(), details);
        register.save(registered, "department", registered.draft(), published);
        var service = new ContractFollowUps(management, store, tasks, clock, CHINA, 3, 7);
        service.dispatch();
        var before = service.plan(author, record.id());
        assertEquals("123456.78", before.contract().amount());
        assertEquals("样例", before.contract().summary());
        assertEquals("内部研发技术内容", before.contract().technicalExcerpt());
        var financeView = service.plan(finance, record.id());
        assertEquals("100000.00", financeView.contract().amount());
        assertEquals(0, financeView.contract().revision());
        assertNull(financeView.contract().summary());
        assertNull(financeView.contract().technicalExcerpt());
        assertNull(financeView.contract().technicalSource());
        assertNull(financeView.contract().partyA());
        assertTrue(financeView.nodes().stream().allMatch(item -> item.kind() == Kind.PAYMENT));
        assertEquals("交付确认单 QA-1", node(before, "系统交付").actualSource());
        assertNull(node(before, "系统交付").taskId());
        assertEquals(1, work.openOwnedBy(author.employeeId()).size());
        var previousAcceptance = node(before, "验收");
        var previousPayment = node(before, "验收款 · 65%");
        assertNull(previousPayment.taskId());
        assertNull(node(before, "质保金 · 5%").taskId());
        assertNull(node(before, "质保到期").taskId());
        var acceptanceTask = List.of(previousAcceptance.taskId());
        assertEquals(List.of(new TaskSummary(previousAcceptance.taskId(), record.title(), previousAcceptance.label(), null)),
            service.taskSummaries(author, acceptanceTask, work));
        assertTrue(service.taskSummaries(author, acceptanceTask, (actor, ids) -> Set.of()).isEmpty());
        assertTrue(service.taskSummaries(finance, acceptanceTask, (actor, ids) -> ids).isEmpty());
        assertTrue(service.taskSummaries(deleteOnly, acceptanceTask, (actor, ids) -> ids).isEmpty());
        assertEquals(previousAcceptance.id(), previousPayment.prerequisiteNodeId());
        assertNull(previousAcceptance.prerequisiteNodeId()); // 合同约定工作日，当前排期不能唯一推算日期。
        assertNull(node(financeView, "验收款 · 65%").prerequisiteNodeId());
        assertThrows(ContractManagement.Missing.class, () -> service.recordActual(new Actor("outsider"), record.id(),
            previousAcceptance.id(), new Actual("2022-03-15", "验收单 A-015")));

        String basis = "验收单 A-015，" + "核对说明".repeat(85);
        var updated = service.recordActual(author, record.id(), previousAcceptance.id(), new Actual("2022-03-15", basis));
        var acceptance = node(updated, "验收");
        assertEquals(1, acceptance.version());
        assertEquals(1, node(service.recordActual(author, record.id(), acceptance.id(),
            new Actual("2022-03-15", basis)), "验收").version());
        assertThrows(IllegalStateException.class, () -> service.recordActual(author, record.id(), acceptance.id(),
            new Actual("2022-03-14", "旧页更正", 0L, "stale")));
        assertEquals(basis, acceptance.actualSource());
        assertEquals(acceptance.id(), node(updated, "验收款 · 65%").prerequisiteNodeId());
        assertEquals("2022-03-15", acceptance.actualOn());
        assertNull(acceptance.taskId());
        assertFalse(work.reminderOpen(previousAcceptance.taskId()));
        assertEquals("2022-03-30", node(updated, "验收款 · 65%").plannedOn());
        assertEquals("2023-03-15", node(updated, "质保金 · 5%").plannedOn());
        assertEquals("2028-03-15", node(updated, "质保到期").plannedOn());
        assertNull(node(updated, "验收款 · 65%").actualOn());
        assertEquals(new DeadlineChange("2022-03-16", "2022-03-30", "2022-03-15", basis, "第5页"),
            node(updated, "验收款 · 65%").deadlineChange());
        assertEquals(new DeadlineChange("2028-03-01", "2028-03-15", "2022-03-15", basis, "第8页"),
            node(updated, "质保到期").deadlineChange());
        assertNull(node(updated, "质保金 · 5%").deadlineChange().originalOn());

        service.dispatch();
        var next = service.plan(author, record.id());
        assertNull(node(next, "验收").taskId());
        assertNull(node(next, "质保到期").taskId());
        assertEquals(node(updated, "质保到期").deadlineChange(), node(next, "质保到期").deadlineChange());
        assertNotEquals(previousPayment.taskId(), node(next, "验收款 · 65%").taskId());
        assertEquals(2, work.openOwnedBy(author.employeeId()).size());
        var releasedPayment = node(next, "验收款 · 65%");
        var paymentIds = List.of(releasedPayment.taskId(), previousAcceptance.taskId());
        assertEquals(List.of(new TaskSummary(releasedPayment.taskId(), record.title(), releasedPayment.label(), "2022-03-30")),
            service.taskSummaries(finance, paymentIds, (actor, ids) -> ids));
        assertThrows(IllegalArgumentException.class, () -> service.taskSummaries(author,
            java.util.Collections.nCopies(101, "task"), work));

        assertTrue(management.ledger(author, 0, 10, null).getFirst().canDelete());
        assertFalse(management.ledger(maintainer, 0, 10, null).getFirst().canDelete());
        var restricted = management.ledger(deleteOnly, 0, 10, null).getFirst();
        assertTrue(restricted.canDelete());
        assertFalse(restricted.canViewDraft());
        assertFalse(restricted.canMaintainFulfillment());
        assertThrows(AccessDenied.class, () -> management.delete(maintainer, record.id(), clock.instant()));
        management.delete(deleteOnly, record.id(), clock.instant());
        assertTrue(register.find(record.id()).isEmpty());
        assertFalse(register.hasContracts(record.customerId()));
        assertTrue(management.ledger(author, 0, 10, null).isEmpty());
        assertThrows(ContractManagement.Missing.class, () -> service.plan(author, record.id()));
        assertEquals(deleteOnly.employeeId(), ledger.find(new Document("_id", record.id())).first()
            .getEmbedded(List.of("deletion", "employeeId"), String.class));
        service.dispatch();
        assertTrue(work.openOwnedBy(author.employeeId()).isEmpty());
        var replacement = new ContractRecord("registered-replacement", record.number(), record.title(), record.customerId(), 1);
        register.register(replacement, "department");
        assertEquals(replacement, management.ledger(author, 0, 10, null).stream()
            .map(item -> register.find(item.id()).orElseThrow()).findFirst().orElseThrow());
      } finally { db.drop(); }
    }
  }

  private static Node node(Plan plan, String label) {
    return plan.nodes().stream().filter(item -> item.label().equals(label)).findFirst().orElseThrow();
  }

  private static State state(ContractLifecycle.Status status) {
    return state(status, new Details("样例", List.of(), List.of(new Clause("核对尾款", "2026-11-23", "第2页")), null, "operator"));
  }

  private static State state(ContractLifecycle.Status status, Details details) {
    boolean completed = status == ContractLifecycle.Status.COMPLETED;
    var lifecycle = ContractLifecycle.Snapshot.register(new ContractLifecycle.Initial("2026-11-01", status,
        completed ? "2026-11-17" : null, completed ? "第5页：双方确认本合同已履行完毕" : null), "operator",
        Instant.parse("2026-11-20T04:00:00Z"));
    return new State(new ContractRecord("sample", "QA-01", "测试合同", "demo", 1), "department",
        new Material(1, null, null, null, null, null, null, null, lifecycle.signedOn(), details),
        null, null, null, lifecycle);
  }

  private static void run(Store store, Tasks tasks, String date) {
    var clock = Clock.fixed(LocalDate.parse(date).atStartOfDay(CHINA).toInstant(), CHINA);
    new ContractFollowUps(null, store, tasks, clock, CHINA, 3, 7).dispatch();
  }

  private static final class Store implements ContractFollowUpStore {
    private State contract;
    private final Map<String, TaskLink> links = new HashMap<>();
    private final Map<String, Planned> plans = new HashMap<>();
    Store(State contract) { this.contract = contract; }
    @Override public List<State> activeAfter(String cursor, int limit) { return cursor.isEmpty() ? List.of(contract) : List.of(); }
    @Override public List<String> pendingRemovalAfter(String cursor, int limit) { return List.of(); }
    @Override public boolean isDeleted(String contractId) { return false; }
    @Override public void finishRemoval(String contractId) {}
    @Override public Map<String, NodeDates> dates(String contractId) {
      var result = new HashMap<String, NodeDates>();
      plans.forEach((id, plan) -> result.put(id, new NodeDates(null, plan, 0)));
      return result;
    }
    @Override public boolean recordActual(String contractId, String nodeId, Actual actual, String employee, Instant at,
        long version) { return true; }
    @Override public boolean recordPlan(String contractId, String nodeId, Planned planned, String employee, Instant at,
        long version, boolean actionable) { return true; }
    @Override public Map<String, TaskLink> tasks(String contractId) { return links; }
    @Override public List<TaskNode> taskNodes(Set<String> ids) { return List.of(); }
    @Override public void linkTask(String id, String nodeId, TaskLink task) { links.put(nodeId, task); }
    @Override public Optional<String> contractForTask(String taskId) { return Optional.empty(); }
  }

  private static final class Tasks implements ContractFollowUps.Tasks {
    private final HashSet<String> open = new HashSet<>();
    private final HashSet<String> dismissed = new HashSet<>();
    private Assignee assignee;
    private String title;
    @Override public Assignee assignee(State contract, Node node) { return new Assignee("finance", "finance-department"); }
    @Override public boolean isOpen(String taskId) { return open.contains(taskId); }
    @Override public boolean dismissed(String taskId) { return dismissed.contains(taskId); }
    @Override public boolean isOwner(String taskId, String employee) { return false; }
    @Override public void ensure(String taskId, String title, Assignee assignee) {
      this.assignee = assignee;
      this.title = title;
      open.add(taskId);
    }
    @Override public void resolve(String taskId) { open.remove(taskId); }
  }
}
