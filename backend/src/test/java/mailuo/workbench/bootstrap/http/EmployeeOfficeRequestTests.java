package mailuo.workbench.bootstrap.http;

import static org.junit.jupiter.api.Assertions.*;
import com.mongodb.client.MongoClients;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import mailuo.workbench.business.office.adapter.out.mongo.MongoOfficeRequestStore;
import mailuo.workbench.business.office.api.OfficeRequest;
import mailuo.workbench.business.office.api.OfficeRequest.*;
import mailuo.workbench.business.office.application.EmployeeOfficeRequests;
import mailuo.workbench.platform.approval.adapter.out.mongo.MongoApprovalStore;
import mailuo.workbench.platform.approval.api.Approvals;
import mailuo.workbench.platform.approval.application.ApprovalService;
import mailuo.workbench.platform.approval.application.ApprovalUnits;
import mailuo.workbench.platform.evidence.adapter.out.fs.FileOriginalStore;
import mailuo.workbench.platform.identity.api.AccessDenied;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.ResourceAccess;
import mailuo.workbench.platform.workflow.adapter.out.mongo.MongoSopDefinitions;
import mailuo.workbench.platform.workflow.adapter.out.mongo.MongoWorkflowRunStore;
import mailuo.workbench.platform.workflow.application.SequentialWorkflows;
import mailuo.workbench.platform.workflow.application.WorkflowTransactions;
import mailuo.workbench.platform.workflow.port.out.WorkflowRunStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

class EmployeeOfficeRequestTests {
  final LocalDateTime start = LocalDateTime.parse("2026-11-27T09:00");
  private Details reimbursement(String amount, String voucher) {
    return new Details(Kind.REIMBURSEMENT, "拜访客户的交通费", amount, voucher, null, null, null, null);
  }

  @Test void validatesMoneyEvidenceAndTimeRanges() {
    assertEquals("20.00", reimbursement("20", "公交凭单").amount());
    assertThrows(IllegalArgumentException.class, () -> reimbursement("2.001", "车票"));
    assertThrows(IllegalArgumentException.class, () -> reimbursement("0", "车票"));
    assertThrows(IllegalArgumentException.class, () -> new Input(UUID.randomUUID(), reimbursement("2", null), null));
    assertThrows(IllegalArgumentException.class, () -> new Receipt("原件.pdf", new byte[]{0, 1, 2, 3}));
    assertThrows(IllegalArgumentException.class, () -> new Details(Kind.LEAVE, "休假", null, null, start, start, "年假", null));
    assertThrows(IllegalArgumentException.class, () -> new Details(Kind.COMP_TIME, "调休", null, null, start, start.plusHours(2), null, ""));
  }

  @Test @EnabledIfEnvironmentVariable(named = "MAILUO_DIRECTORY_TEST_MONGO", matches = ".+")
  void allKindsReachScopedInboxAndReplayTheSameImmutableRequest(@TempDir Path originalRoot) throws Exception {
    var employee = new Actor("employee");
    var reviewer = new Actor("reviewer");
    var stranger = new Actor("other");
    try (var mongo = MongoClients.create(System.getenv("MAILUO_DIRECTORY_TEST_MONGO"))) {
      var database = mongo.getDatabase("qa_office_" + UUID.randomUUID().toString().replace("-", ""));
      try {
        var clock = Clock.systemUTC();
        var json = JsonMapper.builder().build();
        var originals = new FileOriginalStore(originalRoot);
        var requests = new EmployeeOfficeRequests(new MongoOfficeRequestStore(database, json), originals);
        var store = new MongoApprovalStore(database, json);
        store.initializeIndexes();
        var runs = new MongoWorkflowRunStore(database, clock);
        runs.initializeIndexes();
        var workflows = new WorkflowTransactions(runs, (c,i) -> ((Input)i).requestKey().toString(),
            (c,i) -> i, json, id -> store.find(id).orElseThrow())
            .advise(new SequentialWorkflows(List.of(requests.record(), ApprovalUnits.review(store, id -> Optional.of("engineering"), clock))));
        var definition = EmployeeOfficeRequests.sop(ApprovalUnits.REVIEW);
        var sops = new MongoSopDefinitions(database);
        sops.register(definition);
        var approvals = new ApprovalService(store, sops, workflows, clock, runs::decided);
        var access = new ResourceAccess() {
          public boolean permits(Actor a, String action, String organization, String person) {
            return a.equals(reviewer) && action.equals("approvals.review") && "engineering".equals(organization);
          }
          public void require(Actor a, String action, String organization, String person) {
            if (!permits(a, action, organization, person)) throw new AccessDenied();
          }
        };
        byte[] original = "%PDF-1.7\nQA receipt".getBytes(StandardCharsets.US_ASCII);
        var claim = new Input(UUID.randomUUID(), reimbursement("30", null), new Receipt("交通费.pdf", original));
        var approval = (Approvals.Request) workflows.execute(definition, employee, claim);
        assertEquals("engineering", approval.organizationId());
        assertEquals(employee.employeeId(), approval.submittedBy());
        assertEquals("报销申请 · ¥30.00", approval.item().title());
        assertEquals(approval, workflows.execute(definition, employee, json.readValue(json.writeValueAsBytes(claim), Input.class)));
        assertThrows(WorkflowRunStore.InputConflict.class, () -> workflows.execute(definition, employee,
            new Input(claim.requestKey(), reimbursement("32", "另一张"), null)));
        for (var details : List.of(new Details(Kind.LEAVE, "休假", null, null, start, start.plusDays(1), "年假", null),
            new Details(Kind.COMP_TIME, "调休", null, null, start, start.plusHours(4), null, "11 月 21 日加班 4 小时"))) {
          var pending = (Approvals.Request) workflows.execute(definition, employee, new Input(UUID.randomUUID(), details, null));
          assertTrue(pending.item().annotation().contains("2026-11-27 09:00"));
        }
        assertEquals(3, approvals.bySubmitter(employee.employeeId(), 0, 50).size());
        assertEquals(3, approvals.pending(Set.of("engineering"), false, reviewer.employeeId(), 0, 50).size());
        assertTrue(approvals.pending(Set.of("other"), false, stranger.employeeId(), 0, 50).isEmpty());
        assertTrue(approvals.pending(Set.of("engineering"), false, employee.employeeId(), 0, 50).isEmpty());
        assertThrows(Approvals.SelfReview.class, () -> approvals.decide(employee, approval.id(), true, null));
        assertThrows(ResponseStatusException.class, () -> ApprovalController.visible(stranger, approval.id(), approvals, access));
        var reopened = new EmployeeOfficeRequests(new MongoOfficeRequestStore(database, json), originals);
        for (var actor : List.of(employee, reviewer)) {
          var visible = ApprovalController.visible(actor, approval.id(), approvals, access);
          assertArrayEquals(original, reopened.receipt(visible).content());
        }
        var approved = approvals.decide(reviewer, approval.id(), true, "已核实");
        assertEquals(Approvals.Status.APPROVED, approved.status());
        assertEquals(approved, workflows.execute(definition, employee, claim));
        assertEquals(2, approvals.pending(Set.of("engineering"), false, reviewer.employeeId(), 0, 50).size());
      } finally { database.drop(); }
    }
  }
}
