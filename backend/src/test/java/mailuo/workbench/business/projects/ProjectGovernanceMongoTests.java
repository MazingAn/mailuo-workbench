package mailuo.workbench.business.projects;

import static mailuo.workbench.business.projects.api.ProjectGovernance.Status.*;
import static org.junit.jupiter.api.Assertions.*;
import com.mongodb.client.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import mailuo.workbench.business.knowledge.adapter.out.mongo.MongoProjectMaterials;
import mailuo.workbench.business.knowledge.api.ProjectMaterials.Document;
import mailuo.workbench.business.knowledge.application.*;
import mailuo.workbench.business.knowledge.port.out.KnowledgeProjects;
import mailuo.workbench.business.knowledge.port.out.ProjectMaterialsStore.Stored;
import mailuo.workbench.business.projects.adapter.out.mongo.*;
import mailuo.workbench.business.projects.api.ProjectExecution.*;
import mailuo.workbench.business.projects.api.ProjectFile;
import mailuo.workbench.business.projects.api.ProjectGovernance.*;
import mailuo.workbench.business.projects.api.ProjectReferences;
import mailuo.workbench.business.projects.application.*;
import mailuo.workbench.platform.directory.adapter.out.mongo.MongoDirectory;
import mailuo.workbench.platform.directory.domain.EmployeeProfile;
import mailuo.workbench.platform.evidence.api.OriginalBlob;
import mailuo.workbench.platform.identity.api.*;
import mailuo.workbench.platform.task.adapter.out.mongo.MongoWorkTasks;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import tools.jackson.databind.json.JsonMapper;

@EnabledIfEnvironmentVariable(named="MAILUO_DIRECTORY_TEST_MONGO", matches=".+")
class ProjectGovernanceMongoTests {
  private final Actor manager = new Actor("manager"), worker = new Actor("worker"), reader = new Actor("reader");
  private final Set<String> denied = new HashSet<>();
  private final Clock clock = Clock.fixed(Instant.parse("2026-11-30T00:00:00Z"), ZoneOffset.UTC);
  private MongoClient client;
  private MongoDatabase db;
  private GovernProjects governance;
  private MyProjects myProjects;
  private ExecuteProjects execution;
  private MongoProjectExecution plans;
  private MongoProjects projects;

  @BeforeEach void setup() {
    client = MongoClients.create(System.getenv("MAILUO_DIRECTORY_TEST_MONGO"));
    db = client.getDatabase("mailuo_qa_governance_" + UUID.randomUUID().toString().replace("-", ""));
    var json = JsonMapper.builder().build();
    var access = new ResourceAccess() {
      public boolean permits(Actor actor, String action, String organization, String owner) {
        if (denied.contains(actor.employeeId())) return false;
        return action.equals("projects.read") || action.equals("knowledge.read") || actor.equals(manager);
      }
      public void require(Actor actor, String action, String organization, String owner) {
        if (!permits(actor,action,organization,owner)) throw new AccessDenied();
      }
    };
    var dir = new MongoDirectory(db);
    dir.ensureOrganization("org", "隔离测试组", null);
    var profile = new EmployeeProfile("org", null, null, null, null, null, List.of(), List.of(), null);
    for (var person : List.of(manager, worker, reader)) dir.ensurePerson(person.employeeId(), "测试"+person.employeeId(), profile);
    plans = new MongoProjectExecution(db, json);
    projects = new MongoProjects(db, json);
    for (var pid : List.of("one", "two")) {
      var template = new ProjectFile.Template("t",1,"模板",null,List.of(),List.of("启动"),List.of());
      var input = new ProjectFile.Input(1,"隔离项目","org","manager",null,"t",1,ProjectFile.Status.ACTIVE,Map.of(),Map.of(),List.of());
      assertTrue(projects.insert(new ProjectFile.Project(pid,1,input,template,List.of(),"manager",clock.instant(),clock.instant())));
      var step = new Step("stage-"+pid,"启动",null,StepState.IN_PROGRESS,"worker",null,null,null,null,42);
      assertTrue(plans.save(new Plan(pid,1,false,List.of(step),"manager",clock.instant()),0));
    }
    var projectService = new Projects(projects, null, access, dir, null, null, clock);
    execution = new ExecuteProjects(projectService, plans, access, dir, clock);
    var documents = new MongoProjectMaterials(db, json);
    for (var id : List.of("public", "finance", "foreign")) {
      var doc = new Document(id, id.equals("foreign") ? "two" : "one", 1, "x.txt", "表单", "files", "摘要", "内容",
          id.equals("finance") ? List.of("财务") : List.of(), null, "manager", clock.instant());
      documents.insert(new Stored(doc, new OriginalBlob("0".repeat(64), 0), null));
    }
    var source = new KnowledgeProjects() {
      public Scope requireReadable(Actor actor,String pid) {
        var data = projectService.requireReadable(actor,pid).information();
        return new Scope(pid,data.organizationId(),data.ownerId(),"t",1,List.of());
      }
      public List<LinkedProject> confirmedForContract(Actor actor, String contract) { return List.of(); }
      public Optional<mailuo.workbench.business.knowledge.api.KnowledgeFile.SourceContract> confirmedContract(Actor actor,String pid,String contract) { return Optional.empty(); }
    };
    var knowledge = new ProjectMaterialsService(null, source, documents, null, null,
        new ProjectKnowledgeAccess(access, who -> true, (who,labels) -> who.equals(manager)), clock);
    var tasks = new MongoWorkTasks(db);
    governance = new GovernProjects(projectService,execution,new MongoGovernanceJournal(db,json),knowledge::visibleIds,dir,tasks,clock);
    myProjects = new MyProjects(projects, plans, tasks, dir, governance);
  }

  @AfterEach void cleanup() {
    try { db.drop(); } finally { client.close(); }
  }

  private Edit task(long version, String request, Status state, String title, String stage, List<String> materials) {
    return new Edit(version, request, Kind.TASK, title, "核查实际情况", state, "worker", "2026-12-10", stage, materials, false, "办理留痕");
  }

  @Test void taskAssigneeHandlesOnlyTheirOwnWorkAndSourceMaterialScopeIsRechecked() {
    var start = task(0,"create",TODO,"核对","stage-one",List.of("public"));
    var initial = governance.save(manager,"one","item",start);
    assertTrue(governance.open(worker,"one").items().getFirst().canHandle());
    assertFalse(governance.open(reader,"one").canManage());
    assertEquals(List.of("STAGE_OWNER","TASK_OWNER"), governance.open(worker,"one").members().stream()
        .filter(m -> m.id().equals("worker")).findFirst().orElseThrow().roles());
    var next = task(1,"work",IN_PROGRESS,"核对","stage-one",List.of("public"));
    assertThrows(AccessDenied.class, () -> governance.save(reader,"one","item",next));
    assertThrows(AccessDenied.class, () -> governance.save(worker,"one","item",task(1,"alter",IN_PROGRESS,"改名","stage-one",List.of())));
    assertThrows(AccessDenied.class, () -> governance.save(worker,"one","item",task(1,"steal",IN_PROGRESS,"核对","stage-one",List.of("foreign"))));
    assertThrows(IllegalArgumentException.class, () -> governance.save(manager,"one","item",task(1,"stage",IN_PROGRESS,"核对","stage-two",List.of())));
    assertThrows(IllegalStateException.class, () -> governance.save(manager,"two","item",task(0,"collide",TODO,"核对","stage-two",List.of())));
    assertEquals(2,governance.save(worker,"one","item",next).version());
    assertEquals(initial,governance.save(manager,"one","item",start));
    assertThrows(IllegalStateException.class, () -> governance.save(manager,"one","item",task(1,"stale",IN_PROGRESS,"核对","stage-one",List.of())));
    var restricted = task(2,"close",DONE,"核对","stage-one",List.of("finance"));
    var result = governance.save(manager,"one","item",restricted);
    assertEquals(List.of("manager","worker","manager"),result.history().stream().map(Event::actorId).toList());
    assertEquals(List.of("public"),result.history().getFirst().materialIds());
    assertTrue(governance.open(worker,"one").items().isEmpty());
    assertTrue(governance.assignedProjects(worker,"",5).isEmpty());
    assertTrue(myProjects.list(worker,"",5).items().stream().allMatch(p -> p.governanceTasks().isEmpty()));
    assertThrows(AccessDenied.class, () -> governance.save(worker,"one","item",next));
    denied.add("worker");
    assertThrows(ProjectReferences.Missing.class, () -> governance.open(worker,"one"));
  }

  @Test void duplicateAndCompetingConcurrentRequestsAppendExactlyOnce() throws Exception {
    var input = task(0,"create",TODO,"清点","stage-one",List.of());
    try (var pool = Executors.newFixedThreadPool(4)) {
      var go = new CountDownLatch(1);
      var results = new ArrayList<Future<Item>>();
      for (int i=0;i<4;i++) results.add(pool.submit(() -> { go.await(); return governance.save(manager,"one","same",input); }));
      go.countDown();
      for (var res : results) assertEquals(1,res.get(10,TimeUnit.SECONDS).version());
      var competing = new CountDownLatch(1);
      var wins = new ArrayList<Future<Boolean>>();
      for (int i=0;i<2;i++) {
        var change = task(1,"compete-"+i,IN_PROGRESS,"清点","stage-one",List.of());
        wins.add(pool.submit(() -> {
          competing.await();
          try { governance.save(manager,"one","same",change); return true; }
          catch (IllegalStateException stale) { return false; }
        }));
      }
      competing.countDown();
      int won = 0;
      for (var win : wins) if (win.get(10, TimeUnit.SECONDS)) won++;
      assertEquals(1,won);
    }
    assertEquals(2, governance.open(manager,"one").items().getFirst().history().size());
    assertThrows(IllegalStateException.class, () -> governance.save(manager,"one","same",task(0,"create",TODO,"异稿","stage-one",List.of())));
  }

  @Test void archivedProjectsAreReadOnlyAndNotesPreserveRecordedStageProgress() {
    governance.save(manager,"one","assigned",task(0,"initial",TODO,"交接","stage-one",List.of()));
    execution.appendNote(manager,"one","stage-one",new AppendNote("note",1L,"完成初核"));
    assertEquals(42,execution.open(manager,"one").plan().steps().getFirst().progressPercent());
    var current = projects.find("one").orElseThrow();
    var i = current.information();
    var info = new ProjectFile.Input(2,i.name(),i.organizationId(),i.ownerId(),null,"t",1,ProjectFile.Status.ARCHIVED,Map.of(),Map.of(),List.of());
    assertTrue(projects.replace(new ProjectFile.Project("one",2,info,current.template(),List.of(),"manager",clock.instant(),clock.instant()),1));
    assertFalse(governance.open(manager,"one").canManage());
    assertTrue(governance.assignedProjects(worker, "", 1).get("one").getFirst().projectArchived());
    assertThrows(IllegalStateException.class, () -> governance.save(manager,"one","archived",task(0,"create",TODO,"归档后","stage-one",List.of())));
  }

  @Test void personalListsFollowCurrentAssigneeAndReadAuthorityIncludingProtectedHistory() {
    var input = task(0,"new",TODO,"跟进现场","stage-one",List.of("public"));
    governance.save(manager,"one","mine",input);
    for (var pid : List.of("one","two")) {
      var step = new Step("stage-"+pid,"项目经理负责的阶段",null,StepState.IN_PROGRESS,"manager",null,null,null,null,42);
      assertTrue(plans.save(new Plan(pid,2,false,List.of(step),"manager",clock.instant()),1));
    }
    assertTrue(myProjects.participates(worker,"one"));
    var mine = myProjects.list(worker,"",1).items().getFirst();
    assertEquals(List.of(mailuo.workbench.business.projects.api.MyProject.Role.TASK_OWNER),mine.roles());
    var entry = governance.assignedProjects(worker,"",10).get("one").getFirst();
    assertEquals(mine.governanceTasks().getFirst(),entry);
    assertEquals("mine",entry.itemId());
    assertEquals("跟进现场",entry.title());
    assertTrue(governance.assignedProjects(reader,"",10).isEmpty());
    assertTrue(myProjects.list(reader,"",1).items().isEmpty());
    governance.save(worker,"one","mine",task(1,"start",IN_PROGRESS,"跟进现场","stage-one",List.of("public")));
    governance.save(worker,"one","mine",task(2,"done",DONE,"跟进现场","stage-one",List.of("public")));
    assertEquals(DONE,governance.assignedProjects(worker,"",10).get("one").getFirst().status());
    denied.add("worker");
    assertTrue(governance.assignedProjects(worker,"",10).isEmpty());
    assertTrue(myProjects.list(worker,"",1).items().isEmpty());
    assertFalse(myProjects.participates(worker,"one"));
    denied.clear();
    var reassign = new Edit(3L,"transfer",Kind.TASK,input.title(),input.description(),DONE,"manager",input.dueOn(),input.stageId(),List.of(),false,"交接给经理");
    governance.save(manager,"one","mine",reassign);
    assertTrue(governance.assignedProjects(worker,"",10).isEmpty());
    assertTrue(myProjects.list(worker,"",1).items().isEmpty());
    assertEquals("mine",governance.assignedProjects(manager,"",10).get("one").getFirst().itemId());
    assertEquals(0, db.getCollection("work_tasks").countDocuments());
  }
}
