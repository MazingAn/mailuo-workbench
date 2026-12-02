package mailuo.workbench.bootstrap.wiring;

import static org.junit.jupiter.api.Assertions.*;
import com.mongodb.ConnectionString;
import com.mongodb.client.MongoClients;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import mailuo.workbench.ai.conversation.adapter.out.mongo.MongoAgentConversations;
import mailuo.workbench.ai.conversation.application.AgentConversations;
import mailuo.workbench.ai.conversation.application.BusinessCapabilities;
import mailuo.workbench.ai.conversation.domain.AgentConversation.Turn;
import mailuo.workbench.bootstrap.http.OfficeRequestActionController;
import mailuo.workbench.bootstrap.ops.SopRunInputs;
import mailuo.workbench.bootstrap.ops.WorkstationDirectoryWriter;
import mailuo.workbench.business.office.adapter.out.mongo.MongoOfficeRequestStore;
import mailuo.workbench.business.office.api.OfficeRequest;
import mailuo.workbench.business.office.application.EmployeeOfficeRequests;
import mailuo.workbench.platform.approval.adapter.out.mongo.MongoApprovalStore;
import mailuo.workbench.platform.approval.api.Approvals;
import mailuo.workbench.platform.approval.application.ApprovalService;
import mailuo.workbench.platform.approval.application.ApprovalUnits;
import mailuo.workbench.platform.directory.api.DirectoryQuery;
import mailuo.workbench.platform.evidence.adapter.out.fs.FileOriginalStore;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.workflow.adapter.out.mongo.MongoSopDefinitions;
import mailuo.workbench.platform.workflow.adapter.out.mongo.MongoWorkflowRunStore;
import mailuo.workbench.platform.workflow.application.SequentialWorkflows;
import mailuo.workbench.platform.workflow.application.WorkflowTransactions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockHttpServletRequest;
import tools.jackson.databind.json.JsonMapper;

class OfficeChatActionTests {
  private static MockHttpServletRequest request(String employee) {
    var request = new MockHttpServletRequest();
    request.addHeader("Authorization", "Bearer " + employee);
    return request;
  }
  private static DirectoryQuery directory() {
    return (DirectoryQuery) Proxy.newProxyInstance(DirectoryQuery.class.getClassLoader(), new Class<?>[]{DirectoryQuery.class},
        (proxy, method, args) -> {
          if (!method.getName().equals("homeOrganizationOf")) throw new AssertionError(method);
          return "unassigned".equals(args[0]) ? Optional.empty() : Optional.of("dept");
        });
  }

  @Test void capabilityPreparesOnlyTheEmployeesClause() {
    var module = new OfficeRequestCapabilityConfiguration().officeRequestCapability(directory());
    var catalog = new BusinessCapabilities(List.of(module));
    var operation = catalog.find("action.office_request").orElseThrow();
    assertEquals(BusinessCapabilities.Mode.CONFIRM, operation.definition().mode());
    assertTrue(catalog.direct("我的报销").isEmpty());
    String source = "请为我发起交通费报销，公交支出 24 元";
    var draft = operation.prepare(new BusinessCapabilities.Request(new Actor("staff"), source, "", List.of()));
    assertEquals(BusinessCapabilities.Status.AWAITING_CONFIRMATION, draft.status());
    assertEquals(source, draft.draft().fields().get("source"));
    assertNull(operation.prepare(new BusinessCapabilities.Request(new Actor("unassigned"), source, "", List.of())).draft());
  }

  @Test @EnabledIfEnvironmentVariable(named = "MAILUO_DIRECTORY_TEST_MONGO", matches = ".+")
  void chatAndPartOwnOneDurableApplicationThroughTheOfficeWorkflow(@TempDir Path folder) throws Exception {
    var environment = System.getenv("MAILUO_DIRECTORY_TEST_MONGO");
    try (var mongo = MongoClients.create(environment)) {
      var db = mongo.getDatabase("qa_office_chat_" + UUID.randomUUID().toString().replace("-", ""));
      try {
        var clock = Clock.systemUTC();
        var json = JsonMapper.builder().build();
        var owner = new Actor("employee");
        var office = new EmployeeOfficeRequests(new MongoOfficeRequestStore(db, json), new FileOriginalStore(folder));
        var approvals = new MongoApprovalStore(db, json);
        approvals.initializeIndexes();
        var runs = new MongoWorkflowRunStore(db, clock);
        runs.initializeIndexes();
        var handlers = new SopRunInputs(List.of(new OfficeRequestConfiguration().officeRequestEntry(directory())));
        var engine = new WorkflowTransactions(runs, handlers::requestKey, handlers::fingerprintInput, json,
            id -> approvals.find(id).orElseThrow()).advise(new SequentialWorkflows(List.of(
                office.record(), ApprovalUnits.review(approvals, directory()::homeOrganizationOf, clock))));
        var definitions = new MongoSopDefinitions(db);
        definitions.register(EmployeeOfficeRequests.sop(ApprovalUnits.REVIEW));
        var service = new ApprovalService(approvals, definitions, engine, clock, runs::decided);
        var storedChats = new MongoAgentConversations(db);
        var chats = new AgentConversations(storedChats, clock);
        String chat = chats.create(owner.employeeId(), "员工办公").id();
        String otherChat = chats.create(owner.employeeId(), "其他会话").id();
        var module = new OfficeRequestCapabilityConfiguration().officeRequestCapability(directory());
        String source = "给我报销公交费用 24 元";
        var result = module.registrations().getFirst().prepare(new BusinessCapabilities.Request(owner, source, "", List.of()));
        var child = new Turn(UUID.randomUUID().toString(), null, source, result.text(), null, Instant.EPOCH, List.of(), result.draft());
        String parent = UUID.randomUUID().toString();
        storedChats.append(owner.employeeId(), chat, new Turn(parent, null, source, result.text(), null, Instant.EPOCH,
            List.of(), null, null, List.of(child))).orElseThrow();
        var writer = new WorkstationDirectoryWriter(new ConnectionString("mongodb://localhost/" + db.getName()));
        var controller = new OfficeRequestActionController(Actor::new, chats, service, definitions, engine, handlers, writer);
        var own = request(owner.employeeId());
        assertNull(controller.review(own, chat, child.id()).receipt());
        assertThrows(AgentConversations.Missing.class, () -> controller.review(own, chat, parent));
        assertThrows(AgentConversations.Missing.class, () -> controller.review(own, otherChat, child.id()));
        assertThrows(AgentConversations.Missing.class, () -> controller.review(request("other"), chat, child.id()));
        var input = json.createObjectNode();
        input.putObject("details").put("kind", "REIMBURSEMENT").put("amount", "24").put("reason", "公交费用").put("voucher", "公交凭单");
        assertThrows(IllegalArgumentException.class, () -> controller.confirm(own, chat, child.id(), input.deepCopy()));
        assertTrue(service.bySubmitter(owner.employeeId(), 0, 50).isEmpty());
        input.put("confirmed", true);
        var first = controller.confirm(own, chat, child.id(), input.deepCopy());
        assertEquals(OfficeRequest.PROCESS, first.sopId());
        assertEquals(Approvals.Status.PENDING, first.status());
        assertEquals(first, controller.confirm(own, chat, child.id(), input.deepCopy()));
        assertEquals(List.of(first), service.bySubmitter(owner.employeeId(), 0, 50));
        var returned = service.decide(new Actor("reviewer"), first.id(), false, "补充票据");
        var reopened = new OfficeRequestActionController(Actor::new, new AgentConversations(new MongoAgentConversations(db), clock),
            service, definitions, engine, handlers, writer);
        assertEquals(returned, reopened.review(own, chat, child.id()).receipt());
        assertEquals(returned, reopened.confirm(own, chat, child.id(), input.deepCopy()));
      } finally { db.drop(); }
    }
  }
}
