package mailuo.workbench.business.projects;

import static org.junit.jupiter.api.Assertions.*;
import static com.mongodb.client.model.Updates.*;
import com.mongodb.client.MongoClients;
import java.time.Instant;
import java.util.*;
import mailuo.workbench.business.projects.adapter.out.mongo.*;
import mailuo.workbench.business.projects.api.MyProject.Role;
import mailuo.workbench.business.projects.api.ProjectExecution.*;
import mailuo.workbench.business.projects.api.ProjectFile.*;
import mailuo.workbench.business.projects.api.ProjectReferences;
import mailuo.workbench.business.projects.application.*;
import mailuo.workbench.platform.directory.adapter.out.mongo.MongoDirectory;
import mailuo.workbench.platform.directory.domain.EmployeeProfile;
import mailuo.workbench.platform.identity.api.*;
import mailuo.workbench.platform.task.adapter.out.mongo.MongoWorkTasks;
import mailuo.workbench.platform.task.api.ProjectWorkItems.*;
import mailuo.workbench.platform.task.domain.WorkTask;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import tools.jackson.databind.json.JsonMapper;

@EnabledIfEnvironmentVariable(named = "MAILUO_DIRECTORY_TEST_MONGO", matches = ".+")
class MyProjectsMongoTests {
  private static final Instant NOW = Instant.parse("2026-11-30T00:00:00Z");

  private Project project(String id, String owner) {
    var input = new Input(0, "项目" + id, "org", owner, "private-customer", "t", 1, Status.ACTIVE,
        Map.of("报价", "secret-quote"), Map.of(), List.of());
    var template = new Template("t", 1, "通用", null, List.of(), List.of("启动"), List.of());
    var link = new ContractLink("private-contract", 4, "主合同", "secret-original", "me", NOW);
    return new Project(id, 1, input, template, List.of(link), "me", NOW, NOW);
  }
  private Plan plan(String id, long version, String stageOwner) {
    return new Plan(id, version, false, List.of(
        new Step("1", "准备", null, StepState.DONE, "other", null, null, "secret-evidence", null),
        new Step("2", "实施", null, StepState.IN_PROGRESS, stageOwner, null, null, null, "secret-note")), "me", NOW);
  }
  private void task(MongoWorkTasks store, String id, String project, String owner) {
    var work = WorkTask.create(id, "实施 " + id, null, "me", owner, "org", NOW, null, project);
    var source = new Source(1, "secret-document", id, "来源标题", "secret-original");
    var item = new Item(id, project, work.title(), "secret-guidance", "secret-criteria", owner, "org", source,
        State.IN_PROGRESS, 1, List.of(new Entry(State.IN_PROGRESS, "me", "secret-history", NOW)), NOW, NOW);
    store.createProjectTask(work, item);
  }

  @Test void currentAssignmentsGrantOnlySafeTeamSummaryAndRecordRemovalTakesEffect() {
    try (var client = MongoClients.create(System.getenv("MAILUO_DIRECTORY_TEST_MONGO"))) {
      var db = client.getDatabase("mailuo_qa_member_projects_" + UUID.randomUUID().toString().replace("-", ""));
      try {
        var json = JsonMapper.builder().build();
        var projects = new MongoProjects(db, json);
        var plans = new MongoProjectExecution(db, json);
        var tasks = new MongoWorkTasks(db);
        tasks.initializeIndexes();
        var directory = new MongoDirectory(db);
        directory.ensureOrganization("org", "测试部门", null);
        var profile = new EmployeeProfile("org", null, null, null, null, null, List.of(), List.of(), null);
        directory.ensurePerson("me", "小明", profile);
        directory.ensurePerson("other", "小张", profile);
        var me = new Actor("me");
        for (String id : List.of("a", "b", "c", "d", "e"))
          assertTrue(projects.insert(project(id, id.equals("a") || id.equals("e") ? "me" : "other")));
        assertTrue(plans.save(plan("a", 1, "me"), 0));
        assertTrue(plans.save(new Plan("b", 1, false, List.of(
            new Step("stage-1","设计",null,StepState.IN_PROGRESS,"other",null,null,null,null),
            new Step("stage-2","验收",null,StepState.TODO,"me",null,null,null,null)), "other", NOW), 0));
        task(tasks, "my-a", "a", "me");
        task(tasks, "other-a", "a", "other");
        task(tasks, "my-c", "c", "me");
        task(tasks, "other-d", "d", "other");

        var denied = new ResourceAccess() {
          public boolean permits(Actor actor, String action, String org, String owner) { return false; }
          public void require(Actor actor, String action, String org, String owner) { throw new AccessDenied(); }
        };
        var management = new Projects(projects, null, denied, directory, null, null, java.time.Clock.systemUTC());
        var governance = new GovernProjects(management, null, new MongoGovernanceJournal(db,json),
            (actor,id,requested) -> Set.of(), directory, tasks, java.time.Clock.systemUTC());
        var service = new MyProjects(projects, plans, tasks, directory, governance);
        assertThrows(ProjectReferences.Missing.class, () -> management.requireReadable(me, "a"));
        var page = service.list(me, null, 2);
        assertEquals("b", page.nextAfter());
        assertEquals(List.of("a","b"), page.items().stream().map(i -> i.id()).toList());
        var a = page.items().getFirst();
        assertEquals(List.of(Role.PROJECT_OWNER, Role.STAGE_OWNER, Role.TASK_OWNER), a.roles());
        assertEquals(50, a.stagePercent());
        assertEquals("实施", a.currentStage());
        assertEquals(List.of("小明","小张"), a.teamTasks().stream().map(t -> t.ownerName()).toList());
        assertTrue(a.teamTasks().getFirst().mine());
        assertFalse(a.teamTasks().getLast().mine());
        assertEquals(List.of(Role.STAGE_OWNER), page.items().getLast().roles());
        assertEquals("设计", page.items().getLast().currentStage());
        assertEquals(List.of(new mailuo.workbench.business.projects.api.MyProject.Stage("验收", StepState.TODO)),
            page.items().getLast().myStages());
        var second = service.list(me, page.nextAfter(), 2);
        assertEquals(List.of("c","e"), second.items().stream().map(i -> i.id()).toList());
        assertEquals(List.of(Role.TASK_OWNER), second.items().getFirst().roles());
        assertNull(second.nextAfter());
        assertNull(second.items().getLast().stagePercent());
        assertTrue(service.list(new Actor("stranger", true), null, 25).items().isEmpty());
        assertTrue(plans.save(plan("b", 2, "other"), 1));
        assertEquals(List.of("a","c","e"), service.list(me, null, 25).items().stream().map(i -> i.id()).toList());
        var taskRows = db.getCollection("work_tasks");
        var taskKey = new org.bson.Document("_id","my-c");
        taskRows.updateOne(taskKey, set("filing","DELETED"));
        assertFalse(service.participates(me,"c"));
        assertFalse(service.list(me,null,25).items().stream().anyMatch(row -> row.id().equals("c")));
        taskRows.updateOne(taskKey, combine(set("filing","ARCHIVED"), set("status","COMPLETED"), set("projectTask.state","PASSED")));
        assertTrue(service.participates(me,"c"));
        assertEquals(State.PASSED, service.list(me,"b",1).items().getFirst().teamTasks().getFirst().state());
        taskRows.deleteOne(taskKey);
        assertFalse(service.participates(me,"c"));
        assertFalse(json.writeValueAsString(page).matches("(?s).*(secret-|private-).*"));
      } finally { db.drop(); }
    }
  }
}
