package mailuo.workbench.platform.task;

import static com.mongodb.client.model.Filters.eq;
import static com.mongodb.client.model.Updates.combine;
import static com.mongodb.client.model.Updates.unset;
import static org.junit.jupiter.api.Assertions.*;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import mailuo.workbench.platform.directory.adapter.out.mongo.MongoDirectory;
import mailuo.workbench.platform.directory.domain.EmployeeProfile;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.ResourceAccess;
import mailuo.workbench.platform.metrics.api.MonthlyMetricProvider;
import mailuo.workbench.platform.task.adapter.out.mongo.MongoTaskCompletions;
import mailuo.workbench.platform.task.adapter.out.mongo.MongoWorkTasks;
import mailuo.workbench.platform.task.api.ProjectWorkItems.Entry;
import mailuo.workbench.platform.task.api.ProjectWorkItems.Source;
import mailuo.workbench.platform.task.api.ProjectWorkItems.State;
import mailuo.workbench.platform.task.application.WorkTasks;
import mailuo.workbench.platform.task.domain.WorkTask;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import tools.jackson.databind.json.JsonMapper;

@EnabledIfEnvironmentVariable(named = "MAILUO_DIRECTORY_TEST_MONGO", matches = ".+")
class PersonalTaskLifecycleMongoTests {
  private static final Instant NOW = Instant.parse("2026-11-28T05:00:00Z");
  private static final Actor OWNER = new Actor("owner");
  private static final Actor NEXT = new Actor("next-owner");
  private static final Actor MANAGER = new Actor("manager", true);
  private MongoClient client;
  private MongoDatabase db;
  private MongoWorkTasks store;
  private WorkTasks tasks;

  @BeforeEach void open() {
    client = MongoClients.create(System.getenv("MAILUO_DIRECTORY_TEST_MONGO"));
    db = client.getDatabase("mailuo_qa_personal_tasks_" + UUID.randomUUID().toString().replace("-", ""));
    var directory = new MongoDirectory(db);
    directory.ensureOrganization("org", "测试部门", null);
    var profile = new EmployeeProfile("org", null, null, null, null, null, List.of(), List.of(), null);
    directory.ensurePerson(OWNER.employeeId(), "原负责人", profile);
    directory.ensurePerson(NEXT.employeeId(), "接手人", profile);
    store = new MongoWorkTasks(db);
    store.initializeIndexes();
    var access = new ResourceAccess() {
      public boolean permits(Actor actor, String action, String org, String person) { return actor.superAdmin(); }
      public void require(Actor actor, String action, String org, String person) {
        if (!permits(actor, action, org, person)) throw new WorkTasks.Forbidden();
      }
    };
    tasks = new WorkTasks(store, directory, Clock.fixed(NOW, ZoneOffset.UTC), access);
  }

  @AfterEach void close() {
    try { db.drop(); } finally { client.close(); }
  }

  @Test void legacyTaskCanExpireAndMoveThroughArchiveAndTrashWithoutLosingTheOutcome() {
    var created = tasks.create(OWNER, "task", "核对安排", "sop", OWNER.employeeId(), "org", NOW);
    db.getCollection("work_tasks").updateOne(eq("_id", "task"), unset("filing"));
    assertEquals(WorkTask.Filing.INBOX, store.find("task").orElseThrow().filing());
    assertThrows(WorkTasks.Forbidden.class, () -> tasks.expire(MANAGER, "task", 1L));
    var expired = tasks.expire(OWNER, "task", 1L);
    assertEquals(WorkTask.Status.EXPIRED, expired.status());
    assertNull(expired.completedAt());
    assertTrue(tasks.openOwnedBy(OWNER.employeeId()).isEmpty());
    assertThrows(IllegalStateException.class, () -> store.saveChange(created.archive("owner", NOW), 1L));
    var archived = tasks.archive(OWNER, "task", expired.version());
    assertThrows(IllegalStateException.class, () -> tasks.archive(OWNER, "task", archived.version()));
    var deleted = tasks.delete(OWNER, "task", archived.version());
    assertEquals(WorkTask.Filing.DELETED, new MongoWorkTasks(db).find("task").orElseThrow().filing());
    assertThrows(WorkTasks.Forbidden.class, () -> tasks.restore(MANAGER, "task", deleted.version()));
    var restored = tasks.restore(OWNER, "task", deleted.version());
    assertEquals(WorkTask.Status.EXPIRED, restored.status());
    assertEquals(WorkTask.Filing.INBOX, restored.filing());
    assertEquals(created, restored.creationReceipt());
    assertEquals(List.of(restored), tasks.forPerson(OWNER, OWNER.employeeId()).history());
    assertTrue(tasks.forPerson(OWNER, OWNER.employeeId()).active().isEmpty());
    assertThrows(IllegalStateException.class, () -> tasks.complete(OWNER, "task", restored.version()));
    assertTrue(restored.getCanReopen());
    assertThrows(WorkTasks.Forbidden.class, () -> tasks.reopen(MANAGER, "task", restored.version()));
    var reopened = tasks.reopen(OWNER, "task", restored.version());
    assertEquals(List.of(reopened), tasks.forPerson(OWNER, OWNER.employeeId()).active());
    assertFalse(reopened.getCanReopen());
    var json = JsonMapper.builder().build();
    var receipt = json.valueToTree(reopened.creationReceipt()).deepCopy().asObject();
    assertFalse(receipt.get("canReopen").asBoolean());
    receipt.remove("canReopen");
    receipt.remove("filing");
    assertEquals(created, json.treeToValue(receipt, WorkTask.class));
  }

  @Test void handoverKeepsPendingResponsibilitiesAndStartsTheNextOwnersInbox() {
    var task = tasks.create(OWNER, "handover", "跟进", null, OWNER.employeeId(), "org");
    assertThrows(WorkTasks.Forbidden.class, () -> tasks.archive(MANAGER, task.id(), task.version()));
    assertThrows(WorkTasks.Forbidden.class, () -> tasks.delete(NEXT, task.id(), task.version()));
    var hidden = tasks.delete(OWNER, task.id(), task.version());
    assertEquals(List.of(hidden), tasks.openOwnedBy(OWNER.employeeId()));
    assertTrue(tasks.forPerson(OWNER, OWNER.employeeId()).active().isEmpty());
    assertThrows(IllegalStateException.class, () -> tasks.complete(OWNER, task.id(), hidden.version()));
    var transferred = tasks.transfer(MANAGER, task.id(), hidden.version(), NEXT.employeeId());
    assertEquals(WorkTask.Filing.INBOX, transferred.filing());
    assertEquals(List.of(transferred), tasks.forPerson(NEXT, NEXT.employeeId()).active());
    assertEquals(List.of(transferred), tasks.forPerson(OWNER, OWNER.employeeId()).history());
    assertThrows(WorkTasks.Forbidden.class, () -> tasks.delete(OWNER, task.id(), transferred.version()));
  }

  @Test void personalFilingAndDismissalDoNotRecreateOrReopenABusinessReminder() {
    String id = "reminder";
    tasks.ensureBusinessReminder(id, "核对", OWNER.employeeId(), "org");
    var hidden = tasks.archive(OWNER, id, 1L);
    assertTrue(tasks.reminderDismissed(id));
    assertFalse(tasks.reminderOpen(id));
    tasks.ensureBusinessReminder(id, "核对", OWNER.employeeId(), "org");
    assertEquals(hidden, tasks.read(OWNER, id));
    var restored = tasks.restore(OWNER, id, hidden.version());
    assertTrue(tasks.reminderOpen(id));
    assertFalse(tasks.reminderDismissed(id));
    tasks.delete(OWNER, id, restored.version());
    tasks.resolveBusinessReminder(id);
    var closed = tasks.read(OWNER, id);
    assertEquals(WorkTask.Filing.DELETED, closed.filing());
    assertEquals(WorkTask.Status.COMPLETED, closed.status());
    assertTrue(tasks.reminderDismissed(id));
    tasks.restore(OWNER, id, closed.version());
    assertFalse(tasks.reminderOpen(id));
    assertFalse(tasks.reminderDismissed(id));
    tasks.ensureBusinessReminder("checked", "核对", OWNER.employeeId(), "org");
    tasks.complete(OWNER, "checked", 1L);
    assertTrue(tasks.reminderDismissed("checked"));
    assertFalse(tasks.read(OWNER, "checked").getCanReopen());
    assertThrows(IllegalStateException.class, () -> tasks.reopen(OWNER, "checked", 2L));
    tasks.ensureBusinessReminder("expired", "核对", OWNER.employeeId(), "org");
    tasks.expire(OWNER, "expired", 1L);
    assertTrue(tasks.reminderDismissed("expired"));
  }

  @Test void completedMonthlyEvidenceSurvivesPersonalFilingIncludingLegacyDocuments() {
    var task = tasks.create(OWNER, "done", "完成核对", null, OWNER.employeeId(), "org");
    var completed = tasks.complete(OWNER, task.id(), task.version());
    db.getCollection("work_tasks").updateOne(eq("_id", task.id()), combine(unset("filing"), unset("completionVersion")));
    var metric = new MongoTaskCompletions(db);
    var period = new MonthlyMetricProvider.Period(NOW.minusSeconds(1), NOW.plusSeconds(1), NOW);
    var refs = new ArrayList<MonthlyMetricProvider.Reference>();
    metric.select(period, OWNER.employeeId(), refs::add);
    var before = metric.evidence(refs);
    assertEquals(1, before.size());
    assertEquals(completed.version(), before.getFirst().version());
    var archive = tasks.archive(OWNER, task.id(), completed.version());
    var trash = tasks.delete(OWNER, task.id(), archive.version());
    var restored = tasks.restore(OWNER, task.id(), trash.version());
    assertEquals(before, metric.evidence(refs));
    var after = new ArrayList<MonthlyMetricProvider.Reference>();
    metric.select(period, OWNER.employeeId(), after::add);
    assertEquals(refs, after);
    assertEquals(completed.completedAt(), tasks.read(OWNER, task.id()).completedAt());
    var reopened = tasks.reopen(OWNER, task.id(), restored.version());
    assertNull(reopened.completedAt());
    after.clear();
    metric.select(period, OWNER.employeeId(), after::add);
    assertTrue(after.isEmpty());
    assertEquals(before, metric.evidence(refs));
    var transferred = tasks.transfer(OWNER, task.id(), reopened.version(), NEXT.employeeId());
    var secondCompletion = tasks.complete(NEXT, task.id(), transferred.version());
    metric.select(period, NEXT.employeeId(), after::add);
    assertEquals(1, after.size());
    assertEquals(secondCompletion.version(), after.getFirst().version());
    assertEquals(NEXT.employeeId(), metric.evidence(after).getFirst().ownerId());
    assertEquals(before, metric.evidence(refs));
  }

  @Test void projectTaskIsOneInboxEntryWithAnImmutableSourceAndIndependentReview() {
    var source = new Source(4, "试验方案", "point-1", "仪表布局", "核对操纵台仪表布局及标注");
    var created = tasks.create("project-a", source.sourceKey(), "核对仪表布局", "逐一比对图纸", "标注与图纸一致",
        "manager", "owner", "org", source);
    var id = created.id();
    assertEquals("manager", created.history().getFirst().actorId());
    assertEquals(created, tasks.find(id).orElseThrow());
    assertEquals(List.of(created), tasks.list("project-a"));
    assertTrue(tasks.list("another-project").isEmpty());
    var todo = tasks.forPerson(OWNER, "owner").active().getFirst();
    assertEquals(id, todo.id());
    assertEquals("project-a", todo.getProjectId());
    assertEquals("project-a", JsonMapper.builder().build().valueToTree(todo).get("projectId").asString());
    assertThrows(IllegalArgumentException.class, () -> tasks.create(OWNER, id, "核对仪表布局", null, "owner", "org"));
    assertThrows(IllegalStateException.class, () -> tasks.complete(MANAGER, id, 1L));
    assertThrows(IllegalStateException.class, () -> tasks.transfer(OWNER, id, 1L, "next-owner"));
    assertThrows(IllegalStateException.class, () -> tasks.move(MANAGER, id, 1L, "org"));
    assertThrows(IllegalStateException.class, () -> tasks.expire(OWNER, id, 1L));
    assertThrows(IllegalStateException.class, () -> tasks.archive(OWNER, id, 1L));
    assertThrows(IllegalStateException.class, () -> tasks.delete(OWNER, id, 1L));
    assertThrows(IllegalStateException.class, () -> tasks.restore(OWNER, id, 1L));
    assertThrows(WorkTasks.Forbidden.class, () -> tasks.submit(id, 1L, "next-owner", "附件 1"));
    assertThrows(IllegalStateException.class, () -> tasks.review(id, 1L, "next-owner", true, "同意"));
    assertThrows(IllegalArgumentException.class, () -> tasks.submit(id, 1L, "owner", " "));
    var submitted = tasks.submit(id, 1L, "owner", "第一版核对记录");
    assertEquals(State.IN_REVIEW, submitted.state());
    assertThrows(IllegalStateException.class, () -> tasks.review(id, 2L, "owner", true, "同意"));
    assertThrows(IllegalStateException.class, () -> tasks.review(id, 1L, "next-owner", true, "过期操作"));
    assertThrows(IllegalArgumentException.class, () -> tasks.review(id, 2L, "next-owner", false, " "));
    var returned = tasks.review(id, 2L, "next-owner", false, "缺少尺寸标注");
    assertEquals(State.RETURNED, returned.state());
    var amended = tasks.submit(id, 3L, "owner", "补充尺寸标注的图纸");
    var passed = tasks.review(id, amended.version(), "next-owner", true, "抽检尺寸一致");
    assertEquals(List.of(State.IN_PROGRESS, State.IN_REVIEW, State.RETURNED, State.IN_REVIEW, State.PASSED),
        passed.history().stream().map(Entry::state).toList());
    assertEquals(List.of("", "第一版核对记录", "缺少尺寸标注", "补充尺寸标注的图纸", "抽检尺寸一致"),
        passed.history().stream().map(Entry::note).toList());
    assertEquals(passed, tasks.create("project-a", source.sourceKey(), "核对仪表布局", "逐一比对图纸",
        "标注与图纸一致", "manager", "owner", "org", source));
    assertThrows(IllegalStateException.class, () -> tasks.create("project-a", source.sourceKey(), "核对仪表布局",
        "逐一比对图纸", "改写已确认要求", "manager", "owner", "org", source));
    assertEquals(1, db.getCollection("work_tasks").countDocuments());
    assertEquals(passed, new MongoWorkTasks(db).projectTask(id).orElseThrow());
    assertTrue(tasks.forPerson(OWNER, "owner").active().isEmpty());
    var done = tasks.forPerson(OWNER, "owner").history().getFirst();
    assertEquals(WorkTask.Status.COMPLETED, done.status());
    assertEquals(passed.version(), done.version());
    assertFalse(done.getCanReopen());
    assertThrows(IllegalStateException.class, () -> tasks.reopen(OWNER, id, done.version()));
    var metric = new MongoTaskCompletions(db);
    var refs = new ArrayList<MonthlyMetricProvider.Reference>();
    metric.select(new MonthlyMetricProvider.Period(NOW.minusSeconds(1), NOW.plusSeconds(1), NOW), "owner", refs::add);
    assertEquals(passed.version(), metric.evidence(refs).getFirst().version());
  }

  @Test void concurrentProjectConfirmationAndCompetingVerdictsWriteOneTaskAndOneDecision() throws Exception {
    var source = new Source(1, "研发计划", "001", "设计核查", "核查设计稿");
    try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
      Callable<String> create = () -> tasks.create("project", "001", "设计核查", "附确认记录", "记录完整",
          "manager", "owner", "org", source).id();
      var confirmations = workers.invokeAll(List.of(create, create, create));
      var id = confirmations.getFirst().get();
      for (var confirmation : confirmations) assertEquals(id, confirmation.get());
      var submitted = tasks.submit(id, 1, "owner", "确认记录第 1 版");
      var entries = List.of(new Entry(State.PASSED, "reviewer-a", "确认完整", NOW),
          new Entry(State.RETURNED, "reviewer-b", "须复核", NOW));
      var outcomes = workers.invokeAll(entries.stream().<Callable<Boolean>>map(entry -> () -> {
        try { store.changeProjectTask(submitted, entry); return true; }
        catch (IllegalStateException conflict) { return false; }
      }).toList());
      assertNotEquals(outcomes.getFirst().get(), outcomes.getLast().get());
      var finalItem = tasks.find(id).orElseThrow();
      var finalTodo = tasks.read(OWNER, id);
      assertEquals(3L, finalItem.version());
      assertEquals(finalItem.history().size(), finalTodo.history().size());
      assertEquals(finalItem.state() == State.PASSED, finalTodo.status() == WorkTask.Status.COMPLETED);
      assertEquals(1, db.getCollection("work_tasks").countDocuments());
    }
  }
}
