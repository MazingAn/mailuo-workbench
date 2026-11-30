package mailuo.workbench.business.workforce;

import static org.junit.jupiter.api.Assertions.*;

import com.mongodb.client.MongoClients;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import mailuo.workbench.bootstrap.http.MarketFollowUpController;
import mailuo.workbench.bootstrap.ops.StandingSops;
import mailuo.workbench.bootstrap.ops.SopRunInputs;
import mailuo.workbench.business.workforce.adapter.in.MarketFollowUpEntry;
import mailuo.workbench.business.crm.adapter.out.mongo.MongoCustomerRelationships;
import mailuo.workbench.business.crm.adapter.out.mongo.MongoCustomers;
import mailuo.workbench.business.crm.api.CustomerDirectory;
import mailuo.workbench.business.crm.api.CustomerGraph.EdgeType;
import mailuo.workbench.business.crm.application.MarketCustomers;
import mailuo.workbench.business.crm.application.CrmCustomers;
import mailuo.workbench.business.crm.port.out.CustomerRelationshipStore.PersonEdge;
import mailuo.workbench.business.workforce.adapter.out.mongo.MongoCommercialStaff;
import mailuo.workbench.business.workforce.adapter.out.mongo.MongoFollowUps;
import mailuo.workbench.business.workforce.api.CommercialStaff.Capability;
import mailuo.workbench.business.workforce.api.MarketFollowUp.Input;
import mailuo.workbench.business.workforce.api.MarketFollowUp.Item;
import mailuo.workbench.business.workforce.application.CommercialWorkforce;
import mailuo.workbench.business.workforce.application.CustomerFollowUpHistory;
import mailuo.workbench.business.workforce.application.MarketFollowUpUnit;
import mailuo.workbench.business.workforce.application.MarketFollowUps;
import mailuo.workbench.platform.directory.adapter.out.mongo.MongoDirectory;
import mailuo.workbench.platform.directory.adapter.out.mongo.MongoReferences;
import mailuo.workbench.platform.directory.api.DirectoryQuery.StandingSop;
import mailuo.workbench.platform.directory.application.DirectoryEditor;
import mailuo.workbench.business.crm.api.CustomerCard;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.application.AccessControl;
import mailuo.workbench.platform.identity.api.AccessDenied;
import mailuo.workbench.platform.identity.api.AccessGrant;
import mailuo.workbench.platform.task.adapter.out.mongo.MongoWorkTasks;
import mailuo.workbench.platform.task.api.TaskReferences;
import mailuo.workbench.platform.task.application.WorkTasks;
import mailuo.workbench.platform.workflow.adapter.out.mongo.MongoComponentDefinitions;
import mailuo.workbench.platform.workflow.adapter.out.mongo.MongoSopDefinitions;
import mailuo.workbench.platform.workflow.application.SequentialWorkflows;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

class MarketFollowUpMongoTests {
  private static Actor employee(String id) { return new Actor(id, false, Set.of(), List.of()); }

  @Test void rejectsCallerIdentityAndTimeInRestAndSopInput() {
    var json = JsonMapper.builder().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
    for (var field : List.of("personId", "recordedBy", "recordedAt")) {
      var form = "{\"requestId\":\"x\",\"subject\":\"联系\",\"outcome\":\"完成\",\"" + field + "\":\"other\"}";
      assertThrows(JacksonException.class, () -> json.readValue(form, MarketFollowUpController.Form.class));
      var input = "{\"customerId\":\"c1\"," + form.substring(1);
      assertThrows(JacksonException.class, () -> json.readValue(input, Input.class));
    }
  }

  @Test void validatesSubjectOutcomeAndRetryKey() {
    assertThrows(IllegalArgumentException.class, () -> new Input("c1", "x", "", "有结果", null, null));
    assertThrows(IllegalArgumentException.class, () -> new Input("c1", "x", "主题", "  ", null, null));
    assertThrows(IllegalArgumentException.class, () -> new Input("c1", " ", "主题", null, "回访", null));
    assertEquals("回访", new Input("c1", "x", " 主题 ", "", " 回访 ", "").nextStep());
  }

  @Test @EnabledIfEnvironmentVariable(named = "MAILUO_DIRECTORY_TEST_MONGO", matches = ".+")
  void recordsAndReplaysThroughTheComponentWithLiveCustomerPositionAndTaskAccess() throws Exception {
    try (var client = MongoClients.create(System.getenv("MAILUO_DIRECTORY_TEST_MONGO"))) {
      var db = client.getDatabase("mailuo_qa_followup_" + UUID.randomUUID().toString().replace("-", ""));
      try {
        var now = Instant.parse("2026-11-18T00:00:00.700Z");
        var clock = Clock.fixed(now, ZoneOffset.UTC);
        var directory = new MongoDirectory(db);
        var editor = new DirectoryEditor(directory, clock);
        var admin = new Actor("admin", true);
        var alice = employee("a");
        var bob = employee("b");
        var manager = employee("business-manager");
        editor.ensureOrganization("market", "市场部", null);
        editor.ensureOrganization("business", "业务部", null);
        editor.ensurePosition("sales", "市场", "market");
        editor.ensurePosition("second", "内勤", "market");
        editor.ensurePosition("maintainer", "客户维护", "business");
        editor.ensurePerson(manager.employeeId(), "商务主管");
        editor.startAppointment(manager.employeeId(), "maintainer", Instant.EPOCH);
        for (var actor : List.of(alice, bob)) {
          editor.ensurePerson(actor.employeeId(), "市场" + actor.employeeId());
          editor.startAppointment(actor.employeeId(), "sales", Instant.EPOCH);
        }
        editor.startAppointment("a", "second", Instant.EPOCH);
        var access = new AccessControl(null, new mailuo.workbench.bootstrap.wiring.DirectoryIdentityView(directory), clock);
        var positions = new CommercialWorkforce(directory, new MongoReferences(db), access, new MongoCommercialStaff(db), clock);
        positions.configure(admin, "sales", 0, Set.of(Capability.MARKETING));
        positions.configure(admin, "maintainer", 0, Set.of(Capability.CUSTOMER_MAINTAINER));
        var links = new MongoCustomerRelationships(db);
        var market = new MarketCustomers(links, positions, directory);
        var customer = new CustomerCard("c1", "业务客户", "business", null, null, null, null, null, true, 0);
        var customers = new MongoCustomers(db);
        customers.insert(customer);
        var owner = new PersonEdge(EdgeType.OWNER, "a");
        var helper = new PersonEdge(EdgeType.COLLABORATOR, "b");
        links.replace("c1", 0L, List.of(owner, helper));
        var tasks = new WorkTasks(new MongoWorkTasks(db), directory, clock, access);
        tasks.create(admin, "t1", "确认交期", null, "a", "market");
        var records = new MongoFollowUps(db);
        var crm = new CrmCustomers(customers, directory, category -> true, positions,
            id -> links.hasPeople(id) || records.hasHistory(id), clock);
        var history = new CustomerFollowUpHistory(crm, positions, directory, records,clock);
        var followUps = new MarketFollowUps(market, tasks, records, clock);
        var components = new MongoComponentDefinitions(db);
        var workflow = new SequentialWorkflows(List.of(MarketFollowUpUnit.create(followUps)), components::find);
        components.register(MarketFollowUpUnit.component());
        var sop = MarketFollowUpUnit.sop();
        var definitions = new MongoSopDefinitions(db);
        definitions.register(sop);
        var cards = new StandingSops(directory, definitions, workflow,
            new SopRunInputs(List.of(new MarketFollowUpEntry(positions))), clock);
        var binding = new StandingSop(sop.id(), sop.version());
        cards.changeBinding("sales", binding, true);
        cards.changeBinding("second", binding, true);
        assertEquals(List.of("sales"), cards.forEmployee(alice).stream().filter(StandingSops.Entry::canRun)
            .map(StandingSops.Entry::positionId).toList());
        assertThrows(AccessDenied.class, () -> cards.currentDefinition(alice, "second", binding));
        var bound = cards.currentDefinition(alice, "sales", binding).orElseThrow().definition();
        var input = new Input("c1", "r1", "确认交期", "周五发货", "电话确认", "t1");
        var first = (Item) workflow.execute(bound, alice, input);
        assertEquals(now, first.recordedAt());
        assertEquals("a", first.recordedBy());
        assertEquals(first, followUps.record(alice, input));
        assertThrows(TaskReferences.Unavailable.class, () -> followUps.record(bob, input));
        var scopedBob = new Actor("b", false, Set.of("tasks.read"), List.of(
            new Actor.Authority(Set.of("tasks.read"), AccessGrant.Scope.DEPARTMENT, Set.of("market"))));
        assertEquals("t1", followUps.record(scopedBob, input).taskId());
        assertNull(followUps.history(bob, "c1", 0, 20).items().getFirst().taskId());

        var standalone = new Input("c1", "r2", "回访", null, "发送规格表", null);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
          Callable<Item> save = () -> followUps.record(alice, standalone);
          var receipts = new HashSet<Item>();
          for (var result : pool.invokeAll(List.of(save, save, save, save))) receipts.add(result.get());
          assertEquals(1, receipts.size());
        }
        assertThrows(IllegalStateException.class, () -> followUps.record(alice,
            new Input("c1", "r2", "变更内容", "已发送", null, null)));
        var page1 = followUps.history(alice, "c1", 0, 1);
        assertEquals(EdgeType.OWNER, page1.customer().role());
        assertEquals("业务客户", page1.customer().name());
        var page2 = followUps.history(alice, "c1", 1, 1);
        assertTrue(page1.hasMore());
        assertFalse(page2.hasMore());
        assertNotEquals(page1.items().getFirst().id(), page2.items().getFirst().id());
        assertEquals(1, followUps.history(bob, "c1", 0, 20).items().size());
        var c2 = new CustomerCard("c2", "另一客户", "business", null, null, null, null, null, true, 0);
        crm.create(manager, c2);
        links.replace("c2", 0, List.of(owner));
        followUps.record(alice, new Input("c2", "r3", "仅属另一客户", "结果", null, null));
        links.replace("c2", 1, List.of());
        assertThrows(IllegalStateException.class, () -> crm.delete(manager, "c2", 1));
        var all = history.read(manager, "c1", 0, 2);
        var last = history.read(manager, "c1", 1, 2);
        assertTrue(all.hasMore());
        assertFalse(last.hasMore());
        assertEquals(1, last.items().size());
        var timeline = history.read(manager, "c1", 0, 20).items();
        assertEquals(3, timeline.size());
        assertEquals(timeline, java.util.stream.Stream.concat(all.items().stream(), last.items().stream()).toList());
        for (var row : timeline) {
          assertEquals("c1", row.customerId());
          assertEquals("市场" + row.recordedBy(), row.recordedByName());
        }
        var json = JsonMapper.builder().build().valueToTree(all.items().getFirst());
        assertFalse(json.has("taskId"));
        assertFalse(json.has("requestId"));
        var reader = new Actor("b", false, Set.of("customers.read"), List.of(
            new Actor.Authority(Set.of("customers.read"), AccessGrant.Scope.DEPARTMENT, Set.of("business"))));
        assertThrows(AccessDenied.class, () -> history.read(reader, "c1", 0, 20));
        assertThrows(CustomerDirectory.Missing.class, () -> history.read(bob, "c1", 0, 20));
        assertThrows(IllegalArgumentException.class, () -> history.read(manager, "c1", -1, 20));
        assertThrows(IllegalArgumentException.class, () -> followUps.history(alice, "c1", Integer.MAX_VALUE, 2));
        assertThrows(IllegalStateException.class, () -> records.checkPersonDeletion("a"));
        tasks.transfer(admin, "t1", 1L, "b");
        assertThrows(TaskReferences.Unavailable.class, () -> followUps.record(alice, input));
        assertTrue(followUps.history(alice, "c1", 0, 20).items().stream().allMatch(i -> i.taskId() == null));
        var newOwner = new PersonEdge(EdgeType.OWNER, "b");
        links.replace("c1", 1, List.of(newOwner, new PersonEdge(EdgeType.COLLABORATOR, "a")));
        customers.update(new CustomerCard("c1", "客户新名称", "business", null, null, null, null, null, true, 1));
        var refreshed = followUps.history(alice, "c1", 0, 20);
        assertEquals(EdgeType.COLLABORATOR, refreshed.customer().role());
        assertEquals("客户新名称", refreshed.customer().name());
        assertEquals("business", refreshed.customer().organizationId());
        links.replace("c1", 2, List.of(newOwner));
        assertThrows(CustomerDirectory.Missing.class, () -> followUps.history(alice, "c1", 0, 20));
        assertEquals(timeline, history.read(manager, "c1", 0, 20).items());
        var beforeLinks=links.get("c1");
        var interview=new Input("c1","crm-interview","需求访谈","核对交付范围","下周确认方案",null);
        var recorded=history.record(manager,interview);assertEquals("商务主管",recorded.recordedByName());assertEquals(now,recorded.recordedAt());
        assertEquals(recorded,history.record(manager,interview));assertEquals(beforeLinks,links.get("c1"));
        assertEquals(4,history.read(manager,"c1",0,20).items().size());
        assertThrows(IllegalStateException.class,()->history.record(manager,new Input("c1","crm-interview","变更主题","变更结果",null,null)));
        assertThrows(IllegalArgumentException.class,()->history.record(manager,new Input("c1","crm-task","访谈","结果",null,"t1")));
        assertThrows(AccessDenied.class,()->history.record(reader,new Input("c1","readonly","访谈","结果",null,null)));
        positions.configure(admin, "maintainer", 1, Set.of());
        assertThrows(CustomerDirectory.Missing.class,()->history.record(manager,interview));
        assertThrows(CustomerDirectory.Missing.class, () -> history.read(manager, "c1", 0, 20));
        assertThrows(CustomerDirectory.Missing.class, () -> workflow.execute(bound, alice, standalone));
        positions.configure(admin, "sales", 1, Set.of());
        assertFalse(cards.forEmployee(bob).getFirst().canRun());
        assertThrows(AccessDenied.class, () -> workflow.execute(sop, bob, input));
        assertThrows(AccessDenied.class, () -> followUps.history(admin, "c1", 0, 20));
      } finally {
        db.drop();
      }
    }
  }
}
