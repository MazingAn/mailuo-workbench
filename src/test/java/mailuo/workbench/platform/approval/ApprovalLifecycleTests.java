package mailuo.workbench.platform.approval;

import static org.junit.jupiter.api.Assertions.*;
import com.mongodb.client.MongoClients;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import mailuo.workbench.platform.approval.adapter.out.mongo.MongoApprovalStore;
import mailuo.workbench.platform.approval.api.Approvals;
import mailuo.workbench.platform.approval.api.WorkItem;
import mailuo.workbench.platform.approval.application.ApprovalService;
import mailuo.workbench.platform.approval.application.ApprovalUnits;
import mailuo.workbench.platform.approval.application.ResourceReviewService;
import mailuo.workbench.business.contracts.api.ContractReviews;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.workflow.adapter.out.mongo.MongoComponentDefinitions;
import mailuo.workbench.platform.workflow.adapter.out.mongo.MongoSopDefinitions;
import mailuo.workbench.platform.workflow.api.ComponentDefinition;
import mailuo.workbench.platform.workflow.api.SopDefinition;
import mailuo.workbench.platform.workflow.application.SequentialWorkflows;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class ApprovalLifecycleTests {
  private static WorkItem item(String key, String annotation) {
    return new WorkItem(key, "材料", "核对材料", annotation, List.of(new WorkItem.ResourceRef("ref", "R1", 3)), "下一岗位", "按指定目标继续");
  }

  @Test
  @EnabledIfEnvironmentVariable(named = "MAILUO_DIRECTORY_TEST_MONGO", matches = ".+")
  void contractReviewIsPinnedAndCannotBeReadOrDecidedThroughGenericApprovals() throws Exception {
    try (var mongo = MongoClients.create(System.getenv("MAILUO_DIRECTORY_TEST_MONGO"))) {
      var database = mongo.getDatabase("qa_contract_reviews_" + UUID.randomUUID().toString().replace("-", ""));
      try {
        var store = new MongoApprovalStore(database, JsonMapper.builder().build());
        store.initializeIndexes();
        var clock = Clock.systemUTC();
        var scoped = new ResourceReviewService(store, clock);
        var contracts = new ContractReviews(scoped);
        var submitter = new Actor("business");
        var reviewer = new Actor("reviewer");
        var gate = ApprovalUnits.review(store, id -> Optional.of("sales"), clock);
        var runner = new SequentialWorkflows(List.of(gate));
        var definition = new SopDefinition("generic", 1, "普通事项", List.of(ApprovalUnits.REVIEW));
        var generic = new ApprovalService(store, new MongoSopDefinitions(database), runner, clock);
        var ordinary = (Approvals.Request) runner.execute(definition, submitter, item("ordinary", ""));
        var pending = contracts.submit(submitter, "C17", 1, "sales");

        assertEquals(pending, contracts.submit(submitter, "C17", 1, "sales"));
        assertEquals(List.of(new WorkItem.ResourceRef("contract", "C17", 1)), pending.item().attachments());
        assertTrue(generic.find(pending.id()).isEmpty());
        assertEquals(List.of(ordinary), generic.bySubmitter("business", 0, 1));
        assertEquals(List.of(ordinary), generic.pending(Set.of("sales"), false, "reviewer", 0, 1));
        assertEquals(List.of(ordinary), generic.pending(Set.of(), true, "reviewer", 0, 1));
        assertThrows(IllegalArgumentException.class, () -> generic.decide(reviewer, pending.id(), true, null));
        assertTrue(scoped.findResourceReview("other", pending.id()).isEmpty());
        assertTrue(contracts.find(ordinary.id()).isEmpty());
        assertThrows(Approvals.SelfReview.class, () -> contracts.decide(submitter, pending.id(), true, null));
        assertThrows(IllegalArgumentException.class, () -> contracts.decide(reviewer, pending.id(), false, " "));
        var returned = contracts.decide(reviewer, pending.id(), false, "来源页码需更正");
        assertEquals("来源页码需更正", returned.reason());
        assertNull(returned.result());
        assertEquals(returned, contracts.decide(reviewer, pending.id(), false, "来源页码需更正"));
        assertThrows(IllegalStateException.class, () -> contracts.decide(reviewer, pending.id(), true, null));

        var corrected = contracts.submit(submitter, "C17", 2, "sales");
        var approved = contracts.decide(reviewer, corrected.id(), true, null);
        assertEquals(Approvals.Status.APPROVED, approved.status());
        assertNull(approved.result());
        assertEquals(approved, contracts.submit(submitter, "C17", 2, "sales"));
        assertEquals(approved, contracts.decide(reviewer, approved.id(), true, null));
        var restored = new ContractReviews(new ResourceReviewService(
            new MongoApprovalStore(database, JsonMapper.builder().build()), clock));
        assertEquals(approved, restored.find(approved.id()).orElseThrow());
        assertEquals(returned, restored.find(returned.id()).orElseThrow());
      } finally { database.drop(); }
    }
  }

  @Test
  void handoffConsumesApprovedMaterialAndIncludesAContentFingerprint() {
    var first = item("stable", "说明");
    var at = java.time.Instant.EPOCH;
    var handoff = ApprovalUnits.handoff();
    var result = handoff.compute(new Approvals.Approved("approval", "reviewer", at, "通过", first));
    assertEquals(first.attachments(), result.attachments());
    assertEquals("通过", result.reason());
    assertTrue(result.sha256().matches("[a-f0-9]{64}"));
    assertThrows(ClassCastException.class, () -> handoff.compute(first));
    assertNotEquals(result.sha256(), handoff.compute(new Approvals.Approved("approval", "reviewer", at, "通过",
        item("stable", "更改"))).sha256());
    assertThrows(IllegalArgumentException.class, () -> new WorkItem.ResourceRef("ref", "R1", 0));
  }

  @Test
  @EnabledIfEnvironmentVariable(named = "MAILUO_DIRECTORY_TEST_MONGO", matches = ".+")
  void immutableInputsAndOneDecisionSurviveRestartAndConcurrentReview() throws Exception {
    try (var mongo = MongoClients.create(System.getenv("MAILUO_DIRECTORY_TEST_MONGO"))) {
      var database = mongo.getDatabase("qa_reviews_" + UUID.randomUUID().toString().replace("-", ""));
      try {
        var json = JsonMapper.builder().build();
        var store = new MongoApprovalStore(database, json);
        store.initializeIndexes();
        var components = new MongoComponentDefinitions(database);
        var definitions = new MongoSopDefinitions(database);
        var clock = Clock.systemUTC();
        var reviewer = new Actor("reviewer");
        var submitter = new Actor("submitter");
        var gate = ApprovalUnits.review(store, id -> Optional.of("dept"), clock);
        var runner = new SequentialWorkflows(List.of(gate, ApprovalUnits.handoff()), components::find);
        var group = new ComponentDefinition("approval-group", 1, "审核交接", WorkItem.INPUT.id(), "handoff.v1",
            List.of(ApprovalUnits.REVIEW, new SopDefinition.Step("workflow.handoff", 1)), "capability");
        runner.validate(group);
        components.register(group);
        components.register(group);
        assertEquals(group, new MongoComponentDefinitions(database).find(group.id(), 1).orElseThrow());
        var definition = new SopDefinition("example", 1, "通用流程",
            List.of(new SopDefinition.Step(group.id(), 1, SopDefinition.Kind.COMPONENT)));
        definitions.register(definition);
        var item = item("key1", "核对版本");
        var pending = (Approvals.Request) runner.execute(definition, submitter, item);
        assertEquals(Approvals.Status.PENDING, pending.status());
        assertEquals("dept", pending.organizationId());
        assertNull(pending.result());
        assertEquals(pending, runner.execute(definition, submitter, item));
        assertThrows(IllegalStateException.class, () -> runner.execute(definition, submitter, item("key1", "不同正文")));

        var restored = new MongoApprovalStore(database, json);
        var freshComponents = new MongoComponentDefinitions(database);
        var freshRunner = new SequentialWorkflows(List.of(ApprovalUnits.review(restored, id -> Optional.of("other"), clock),
            ApprovalUnits.handoff()), freshComponents::find);
        var service = new ApprovalService(restored, new MongoSopDefinitions(database), freshRunner, clock);
        assertEquals(List.of(pending), service.bySubmitter(submitter.employeeId(), 0, 10));
        assertEquals(List.of(pending), service.pending(Set.of("dept"), false, reviewer.employeeId(), 0, 10));
        assertTrue(service.pending(Set.of("other"), false, reviewer.employeeId(), 0, 10).isEmpty());
        assertThrows(Approvals.SelfReview.class, () -> service.decide(submitter, pending.id(), true, null));
        assertThrows(IllegalArgumentException.class, () -> service.decide(reviewer, pending.id(), false, " "));
        var approved = service.decide(reviewer, pending.id(), true, "核准");
        var output = (JsonNode) approved.result();
        assertEquals("下一岗位", output.path("nextAgent").asText());
        assertEquals(3, output.path("attachments").get(0).path("version").asInt());
        assertEquals(approved, service.decide(reviewer, pending.id(), true, "核准"));
        assertEquals(approved, freshRunner.execute(definition, submitter, item));
        assertThrows(IllegalStateException.class, () -> service.decide(reviewer, pending.id(), false, "改变"));

        var rejected = (Approvals.Request) runner.execute(definition, submitter, item("key2", "说明"));
        var returned = service.decide(reviewer, rejected.id(), false, "缺少依据");
        assertEquals(Approvals.Status.RETURNED, returned.status());
        assertNull(returned.result());
        assertEquals("缺少依据", returned.reason());

        var race = (Approvals.Request) runner.execute(definition, submitter, item("key3", "并发"));
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
          Callable<Boolean> decide = () -> {
            start.await();
            try {
              service.decide(new Actor(UUID.randomUUID().toString()), race.id(), true, "一致");
              return true;
            } catch (IllegalStateException conflict) {
              return false;
            }
          };
          var first = pool.submit(decide); var second = pool.submit(decide); start.countDown();
          assertNotEquals(first.get(), second.get());
        }
        assertEquals(Approvals.Status.APPROVED, service.find(race.id()).orElseThrow().status());
      } finally { database.drop(); }
    }
  }
}
