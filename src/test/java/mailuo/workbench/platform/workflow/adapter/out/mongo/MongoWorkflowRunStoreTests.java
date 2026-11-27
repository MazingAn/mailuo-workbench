package mailuo.workbench.platform.workflow.adapter.out.mongo;

import static com.mongodb.client.model.Filters.eq;
import static org.junit.jupiter.api.Assertions.*;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import mailuo.workbench.platform.workflow.port.out.WorkflowRunStore.Start;
import mailuo.workbench.platform.workflow.port.out.WorkflowRunStore.State;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named = "MAILUO_DIRECTORY_TEST_MONGO", matches = ".+")
class MongoWorkflowRunStoreTests {
  private static final Clock CLOCK = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC);
  private MongoClient client;
  private MongoDatabase db;
  private MongoWorkflowRunStore runs;

  @BeforeEach void setUp() {
    client = MongoClients.create(System.getenv("MAILUO_DIRECTORY_TEST_MONGO"));
    db = client.getDatabase("qa_workflow_runs_" + UUID.randomUUID().toString().replace("-", ""));
    runs = new MongoWorkflowRunStore(db, CLOCK);
    runs.initializeIndexes();
  }

  @AfterEach void tearDown() {
    try { db.drop(); } finally { client.close(); }
  }

  private Start start(String runId) {
    return new Start(runId, "employee", "sop", 1, "request-fingerprint", "plan-fingerprint", 3);
  }

  @Test void replayUsesTheOriginalPlanAndRequestAndKeepsOnlyRunMetadata() {
    var start = start("a");
    assertEquals(new State(0, "RUNNING"), runs.open(start));
    runs.advance("a", 0, "RUNNING");
    var collection = db.getCollection("workflow_runs");
    Document original = collection.find(eq("_id", "a")).first();
    assertNotNull(original);
    assertEquals(Set.of("_id", "employeeId", "sopId", "sopVersion", "requestFingerprint", "planFingerprint",
        "stepCount", "nextStep", "status", "createdAt", "updatedAt"), original.keySet());
    var restored = new MongoWorkflowRunStore(db, Clock.systemUTC());
    assertEquals(new State(1, "RUNNING"), restored.open(start));
    assertThrows(IllegalStateException.class, () -> restored.open(
        new Start("a", "employee", "sop", 1, "other", start.planFingerprint(), 3)));
    assertThrows(IllegalStateException.class, () -> restored.open(
        new Start("a", "employee", "sop", 1, start.requestFingerprint(), "reordered-plan", 3)));
    assertEquals(original, collection.find(eq("_id", "a")).first());
    assertEquals(1, collection.countDocuments());
  }

  @Test void concurrentOpenAndRetryAdvanceOnceAndLateFailuresCannotRewind() throws Exception {
    var start = start("a");
    var restored = new MongoWorkflowRunStore(db, CLOCK);
    try (var pool = Executors.newFixedThreadPool(2)) {
      var open = new CountDownLatch(1);
      Callable<State> firstOpen = () -> { open.await(); return runs.open(start); };
      var first = pool.submit(firstOpen);
      var second = pool.submit(firstOpen);
      open.countDown();
      assertEquals(new State(0, "RUNNING"), first.get());
      assertEquals(first.get(), second.get());

      runs.fail("a", 0);
      assertEquals(new State(0, "FAILED"), restored.open(start));
      var retry = new CountDownLatch(1);
      var left = pool.submit(() -> { retry.await(); return runs.advance("a", 0, "RUNNING"); });
      var right = pool.submit(() -> { retry.await(); return restored.advance("a", 0, "RUNNING"); });
      retry.countDown();
      assertEquals(new State(1, "RUNNING"), left.get());
      assertEquals(left.get(), right.get());
    }
    runs.fail("a", 0);
    assertEquals(new State(1, "RUNNING"), restored.open(start));
    assertEquals(new State(2, "RUNNING"), restored.advance("a", 1, "RUNNING"));
    assertEquals(new State(3, "COMPLETED"), restored.advance("a", 2, "COMPLETED"));
    runs.fail("a", 3);
    assertEquals(new State(3, "COMPLETED"), runs.advance("a", 3, "RUNNING"));
    assertEquals(1, db.getCollection("workflow_runs").countDocuments());
  }

  @Test void waitingAndAuthoritativeDecisionReplayPreserveTheFirstTerminalState() {
    var first = start("a");
    var second = start("b");
    runs.open(first);
    runs.open(second);
    runs.decided("historical-without-run", true);
    runs.advance("a", 0, "RUNNING");
    runs.decided("review-a", true);
    runs.waiting("a", 1, "review-a");
    assertThrows(IllegalStateException.class, () -> runs.waiting("a", 1, "review-b"));
    assertThrows(IllegalStateException.class, () -> runs.waiting("b", 0, "review-a"));
    assertEquals(new State(0, "RUNNING"), runs.open(second));
    runs.fail("a", 1);
    assertEquals(new State(1, "WAITING"), runs.advance("a", 1, "RUNNING"));
    // 建联后重放权威审批结果，涵盖 decided 早于 waiting 的交错顺序。
    runs.decided("review-a", true);
    runs.waiting("a", 1, "review-a");
    runs.decided("review-a", false);
    assertEquals(new State(3, "COMPLETED"), runs.open(first));

    runs.advance("b", 0, "RUNNING");
    runs.fail("b", 1);
    runs.waiting("b", 1, "review-b");
    runs.decided("review-b", false);
    runs.waiting("b", 1, "review-b");
    runs.decided("review-b", true);
    assertEquals(new State(1, "RETURNED"), runs.open(second));
  }
}
