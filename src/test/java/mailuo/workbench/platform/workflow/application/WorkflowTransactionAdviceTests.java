package mailuo.workbench.platform.workflow.application;

import static com.mongodb.client.model.Filters.eq;
import static com.mongodb.client.model.Updates.setOnInsert;
import static org.junit.jupiter.api.Assertions.*;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.UpdateOptions;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import mailuo.workbench.platform.approval.adapter.out.mongo.MongoApprovalStore;
import mailuo.workbench.platform.approval.api.Approvals;
import mailuo.workbench.platform.approval.api.WorkItem;
import mailuo.workbench.platform.approval.application.ApprovalService;
import mailuo.workbench.platform.approval.application.ApprovalUnits;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.workflow.adapter.out.mongo.MongoSopDefinitions;
import mailuo.workbench.platform.workflow.adapter.out.mongo.MongoWorkflowRunStore;
import mailuo.workbench.platform.workflow.api.SopDefinition;
import mailuo.workbench.platform.workflow.api.WorkUnit;
import mailuo.workbench.platform.workflow.api.Workflows;
import mailuo.workbench.platform.workflow.port.out.WorkflowRunStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import tools.jackson.databind.json.JsonMapper;

@EnabledIfEnvironmentVariable(named = "MAILUO_DIRECTORY_TEST_MONGO", matches = ".+")
class WorkflowTransactionAdviceTests {
  private static final WorkUnit.Contract<String> TEXT = new WorkUnit.Contract<>("text.v1", String.class);
  private static final Actor AUTHORIZED = new Actor("employee", false, Set.of("receipt.read"));
  private static final SopDefinition SOP = new SopDefinition("receipt", 1, "登记后生成说明",
      List.of(new SopDefinition.Step("write", 1), new SopDefinition.Step("format", 1)));
  private final List<String> writes = new ArrayList<>();
  private final List<String> reads = new ArrayList<>();
  private final AtomicBoolean breakFormattingOnce = new AtomicBoolean(true);
  private MongoClient client;
  private MongoDatabase db;

  @BeforeEach void setUp() {
    client = MongoClients.create(System.getenv("MAILUO_DIRECTORY_TEST_MONGO"));
    db = client.getDatabase("qa_workflow_advice_" + UUID.randomUUID().toString().replace("-", ""));
    store().initializeIndexes();
  }

  @AfterEach void tearDown() {
    try { db.drop(); } finally { client.close(); }
  }

  private MongoWorkflowRunStore store() {
    return new MongoWorkflowRunStore(db, Clock.systemUTC());
  }

  private Workflows rebuild(WorkflowRunStore store) {
    var receipts = db.getCollection("business_receipts");
    var write = WorkUnit.recoverable("write", 1, "业务登记", TEXT, TEXT, (context, input) -> {
      var key = context.operationKey();
      assertNotNull(key);
      writes.add(key);
      receipts.updateOne(eq("_id", key), setOnInsert("content", input), new UpdateOptions().upsert(true));
      return receipts.find(eq("_id", key)).first().getString("content");
    }, (context, input) -> {
      reads.add(context.operationKey());
      if (!context.actor().hasPermission("receipt.read")) throw new SecurityException("回执读取权限已撤销");
      return receipts.find(eq("_id", context.operationKey())).first().getString("content");
    });
    var format = WorkUnit.pure("format", 1, "生成说明", TEXT, TEXT, input -> {
      if (breakFormattingOnce.getAndSet(false)) throw new IllegalStateException("生成说明时中断");
      return "回执：" + input;
    });
    var transactions = new WorkflowTransactions(store, (contract, input) -> "request-1",
        (contract, input) -> input, JsonMapper.builder().build(), id -> null);
    return transactions.advise(new SequentialWorkflows(List.of(write, format)));
  }

  @Test void restartBetweenDomainWriteAndProgressRetriesOneBusinessEffectThenRechecksAccess() throws Exception {
    String input = "已核对";
    var original = rebuild(new InterruptBeforeFirstAdvance(store()));
    assertThrows(IllegalStateException.class, () -> original.execute(SOP, AUTHORIZED, input));
    assertPosition(0, "FAILED");
    assertEquals(1, db.getCollection("business_receipts").countDocuments());
    assertEquals(1, writes.size());
    String operationKey = writes.getFirst();

    // 第一次重启恢复未确认的业务写入，随后纯计算失败；第二次重启只读已确认回执。
    var restart = rebuild(store());
    assertThrows(IllegalStateException.class, () -> restart.execute(SOP, AUTHORIZED, input));
    assertPosition(1, "FAILED");
    assertEquals(List.of(operationKey, operationKey), writes);
    assertTrue(reads.isEmpty());
    var recovered = rebuild(store());
    assertEquals("回执：已核对", recovered.execute(SOP, AUTHORIZED, input));
    assertPosition(2, "COMPLETED");
    assertEquals(List.of(operationKey), reads);

    var replay = rebuild(store());
    assertThrows(IllegalStateException.class, () -> replay.execute(SOP, AUTHORIZED, "更换原文"));
    assertEquals(List.of(operationKey, operationKey), reads);
    assertThrows(SecurityException.class, () -> replay.execute(SOP, new Actor(AUTHORIZED.employeeId()), input));
    assertPosition(2, "COMPLETED");
    assertEquals("回执：已核对", replay.execute(SOP, AUTHORIZED, input));
    assertEquals(List.of(operationKey, operationKey, operationKey, operationKey), reads);
    assertEquals(List.of(operationKey, operationKey), writes);
    assertEquals(1, db.getCollection("business_receipts").countDocuments());
  }

  @Test void approvalDecisionAfterWaitingCompletesTheRunAndReplaysTheSameReceipt() throws Exception {
    exerciseApproval(false);
  }

  @Test void returnBeforeWaitingIsRecoveredFromTheAuthoritativeReceipt() throws Exception {
    exerciseApproval(true);
  }

  private void exerciseApproval(boolean returnEarly) throws Exception {
    var clock = Clock.systemUTC();
    var json = JsonMapper.builder().build();
    var approvals = new MongoApprovalStore(db, json);
    approvals.initializeIndexes();
    var definitions = new MongoSopDefinitions(db);
    var runs = store();
    var reviewer = new Actor("reviewer");
    var gate = ApprovalUnits.review(approvals, who -> Optional.of("dept"), clock);
    var handoff = ApprovalUnits.handoff();
    var process = new SopDefinition("review", 1, "审批后交接",
        List.of(ApprovalUnits.REVIEW, new SopDefinition.Step(handoff.id(), handoff.version())));
    definitions.register(process);
    var service = new ApprovalService(approvals, definitions, new SequentialWorkflows(List.of(gate, handoff)),
        clock, runs::decided);
    var interleaved = WorkUnit.approval(gate.id(), gate.version(), gate.name(), gate.inputType(), gate.outputType(),
        (context, input) -> {
          var request = (Approvals.Request) gate.pause(context, input);
          if (returnEarly && request.status() == Approvals.Status.PENDING)
            service.decide(reviewer, request.id(), false, "需要补充资料");
          return request;
        });
    var workflows = new WorkflowTransactions(runs, (contract, input) -> ((WorkItem) input).requestKey(),
        (contract, input) -> input, json, id -> approvals.find(id).orElseThrow())
        .advise(new SequentialWorkflows(List.of(interleaved, handoff)));
    var item = new WorkItem("review-key", "材料", "核对", "", List.of(), "下一岗位", "");
    var receipt = (Approvals.Request) workflows.execute(process, AUTHORIZED, item);
    if (returnEarly) {
      assertEquals(Approvals.Status.RETURNED, receipt.status());
      assertPosition(0, "RETURNED");
    } else {
      assertEquals(Approvals.Status.PENDING, receipt.status());
      assertPosition(0, "WAITING");
      receipt = service.decide(reviewer, receipt.id(), true, "核准");
      assertEquals(Approvals.Status.APPROVED, receipt.status());
      assertNotNull(receipt.result());
      assertPosition(2, "COMPLETED");
    }
    assertEquals(receipt, workflows.execute(process, AUTHORIZED, item));
    assertEquals(1, db.getCollection("approval_requests").countDocuments());
  }

  private void assertPosition(int index, String status) {
    var runs = db.getCollection("workflow_runs");
    assertEquals(1, runs.countDocuments());
    var row = runs.find().first();
    assertNotNull(row);
    assertEquals(index, row.getInteger("nextStep").intValue());
    assertEquals(status, row.getString("status"));
  }

  private record InterruptBeforeFirstAdvance(WorkflowRunStore delegate) implements WorkflowRunStore {
    @Override public State open(Start start) { return delegate.open(start); }
    @Override public State advance(String runId, int expectedNext, String status) {
      if (expectedNext == 0) throw new IllegalStateException("业务已提交，推进位置前中断");
      return delegate.advance(runId, expectedNext, status);
    }
    @Override public void fail(String runId, int expectedNext) { delegate.fail(runId, expectedNext); }
    @Override public void waiting(String runId, int expectedNext, String id) { delegate.waiting(runId, expectedNext, id); }
    @Override public void decided(String id, boolean approved) { delegate.decided(id, approved); }
  }
}
