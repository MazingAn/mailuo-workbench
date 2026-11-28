package mailuo.workbench.business.projects;

import static org.junit.jupiter.api.Assertions.*;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import mailuo.workbench.business.projects.adapter.out.mongo.MongoProjectExecution;
import mailuo.workbench.business.projects.adapter.out.mongo.MongoProjects;
import mailuo.workbench.business.projects.api.ProjectExecution.*;
import mailuo.workbench.business.projects.api.ProjectFile.*;
import mailuo.workbench.business.projects.api.ProjectReferences;
import mailuo.workbench.business.projects.application.ExecuteProjects;
import mailuo.workbench.business.projects.application.Projects;
import mailuo.workbench.platform.identity.api.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import tools.jackson.databind.json.JsonMapper;

@EnabledIfEnvironmentVariable(named="MAILUO_DIRECTORY_TEST_MONGO", matches=".+")
class ProjectStageNotesMongoTests {
  private final JsonMapper json = JsonMapper.builder().build();
  private final Actor actor = new Actor("owner");
  private final Set<String> grants = new HashSet<>(Set.of("projects.read", "projects.manage"));
  private MongoClient client;
  private MongoDatabase database;
  private MongoProjectExecution store;
  private ExecuteProjects execution;
  private final ResourceAccess access = new ResourceAccess() {
    public boolean permits(Actor actor, String action, String organization, String owner) { return grants.contains(action); }
    public void require(Actor actor, String action, String organization, String owner) {
      if (!permits(actor, action, organization, owner)) throw new AccessDenied();
    }
  };

  @BeforeEach void createTestDatabase() {
    client = MongoClients.create(System.getenv("MAILUO_DIRECTORY_TEST_MONGO"));
    database = client.getDatabase("mailuo_qa_stage_notes_" + UUID.randomUUID().toString().replace("-", ""));
    var projects = new MongoProjects(database, json);
    var template = new Template("general", 1, "通用", null, List.of(), List.of("准备", "交付"), List.of());
    var data = new Input(1, "隔离验收项目", "dept", "owner", null, "general", 1,
        Status.ACTIVE, Map.of(), Map.of(), List.of());
    projects.insert(new Project("p", 1, data, template, List.of(), "owner", Instant.EPOCH, Instant.EPOCH));
    store = new MongoProjectExecution(database, json);
    var service = new Projects(projects, null, access, null, null, null, Clock.systemUTC());
    execution = new ExecuteProjects(service, store, access, null, Clock.systemUTC());
  }
  @AfterEach void clearTestDatabase() {
    try { database.drop(); } finally { client.close(); }
  }
  @Test void repeatedConfirmationAfterEditsReturnsTheCommittedReceiptAndPreservesAllOtherStageFields() {
    var stage = new Step("phase-1", "现场核对", "逐项核实", StepState.BLOCKED, "owner", "2026-11-30",
        null, "签到表", "等待甲方确认");
    var nextStage = execution.open(actor, "p").plan().steps().getLast();
    assertTrue(store.save(new Plan("p", 1, true, List.of(stage, nextStage), "owner", Instant.EPOCH), 0));
    var append = new AppendNote("confirm-1", 1L, "点位表改到周五核对");
    assertTrue(execution.noteReceipt(actor, "p", "phase-1", append.requestId()).isEmpty());
    var receipt = execution.appendNote(actor, "p", "phase-1", append);
    assertEquals(new NoteReceipt("confirm-1", "p", "phase-1", "现场核对", 2), receipt);
    var saved = new MongoProjectExecution(database, json).find("p").orElseThrow();
    assertEquals(List.of(new Step(stage.id(), stage.title(), stage.guidance(), stage.state(), stage.ownerId(),
        stage.plannedOn(), null, stage.evidence(), "等待甲方确认\n点位表改到周五核对"), nextStage), saved.steps());
    assertTrue(saved.historical());
    assertTrue(store.save(new Plan("p", 3, false, saved.steps(), "editor", Instant.EPOCH), 2));
    assertEquals(receipt, execution.appendNote(actor, "p", "phase-1", append));
    assertEquals(receipt, execution.noteReceipt(actor, "p", "phase-1", append.requestId()).orElseThrow());
    assertEquals(3, store.find("p").orElseThrow().version());
    assertThrows(IllegalStateException.class, () -> execution.appendNote(actor, "p", "phase-1", new AppendNote("confirm-1", 1L, "不同的内容")));
    assertThrows(IllegalStateException.class, () -> execution.appendNote(actor, "p", "phase-2", append));
    assertThrows(IllegalStateException.class, () -> execution.appendNote(actor, "p", "phase-1", new AppendNote("fresh", 1L, "过期草稿")));
    assertTrue(execution.noteReceipt(actor, "p", "phase-1", "fresh").isEmpty());
    assertTrue(execution.noteReceipt(new Actor("another"), "p", "phase-1", append.requestId()).isEmpty());
    assertTrue(execution.noteReceipt(actor, "p", "phase-2", append.requestId()).isEmpty());
    grants.remove("projects.manage");
    assertThrows(AccessDenied.class, () -> execution.appendNote(actor, "p", "phase-1", append));
    grants.clear();
    assertThrows(ProjectReferences.Missing.class, () -> execution.noteReceipt(actor, "p", "phase-1", append.requestId()));
  }
  @Test void concurrentFirstConfirmationCreatesOnePlanAndOneNote() throws Exception {
    var gate = new CountDownLatch(1);
    var append = new AppendNote("confirm-start", 0L, "首条备注");
    try (var pool = Executors.newFixedThreadPool(4)) {
      var calls = new ArrayList<Future<NoteReceipt>>();
      for (int i = 0; i < 4; i++) calls.add(pool.submit(() -> {
        gate.await();
        return execution.appendNote(actor, "p", "phase-1", append);
      }));
      gate.countDown();
      for (var call : calls) assertEquals(1, call.get(10, TimeUnit.SECONDS).version());
    }
    var saved = execution.open(actor, "p").plan();
    assertEquals(1, saved.version());
    assertEquals("首条备注", saved.steps().getFirst().note());
    assertThrows(IllegalArgumentException.class, () -> execution.appendNote(actor, "p", "phase-1", new AppendNote("too-long", 1L, "字".repeat(3000))));
    assertTrue(execution.noteReceipt(actor, "p", "phase-1", "too-long").isEmpty());
  }
}
