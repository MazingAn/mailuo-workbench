package mailuo.workbench.business.crm;

import static org.junit.jupiter.api.Assertions.*;

import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import mailuo.workbench.business.contracts.adapter.out.mongo.MongoContractRegister;
import mailuo.workbench.business.contracts.api.ContractRecord;
import mailuo.workbench.business.contracts.application.ContractManagement;
import mailuo.workbench.business.contracts.application.ContractRegistration;
import mailuo.workbench.business.crm.adapter.out.mongo.MongoCustomerRelationships;
import mailuo.workbench.business.crm.adapter.out.mongo.MongoCustomers;
import mailuo.workbench.business.crm.api.CrmPositionAccess;
import mailuo.workbench.business.crm.api.CustomerDirectory;
import mailuo.workbench.business.crm.api.CustomerGraph;
import mailuo.workbench.business.crm.api.MarketCustomerAccess.Customer;
import mailuo.workbench.business.crm.application.CrmCustomers;
import mailuo.workbench.business.crm.application.CustomerImports;
import mailuo.workbench.business.crm.application.CustomerRelationships;
import mailuo.workbench.business.crm.application.MarketCustomers;
import mailuo.workbench.business.crm.port.out.CustomerStore.Scopes;
import mailuo.workbench.business.crm.port.out.CustomerStore.Search;
import mailuo.workbench.business.workforce.adapter.out.mongo.MongoCommercialStaff;
import mailuo.workbench.business.workforce.api.CommercialStaff.Capability;
import mailuo.workbench.business.workforce.application.CommercialWorkforce;
import mailuo.workbench.platform.directory.adapter.out.mongo.MongoDirectory;
import mailuo.workbench.platform.directory.adapter.out.mongo.MongoReferences;
import mailuo.workbench.platform.directory.application.DirectoryEditor;
import mailuo.workbench.business.crm.api.CustomerCard;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.ResourceAccess;
import mailuo.workbench.platform.identity.application.AccessControl;
import mailuo.workbench.platform.identity.api.AccessDenied;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.bson.Document;
import tools.jackson.databind.json.JsonMapper;

@EnabledIfEnvironmentVariable(named = "MAILUO_DIRECTORY_TEST_MONGO", matches = ".+")
class CustomerRelationshipMongoTests {
  private final Actor manager = new Actor("sales-manager");
  private final Actor reader = new Actor("sales-reader");
  private final Actor outsider = new Actor("outside");
  private final Clock clock = Clock.fixed(Instant.parse("2026-11-18T00:00:00.500Z"), ZoneOffset.UTC);
  private final CrmPositionAccess access = new CrmPositionAccess() {
    public Set<String> readableOrganizations(Actor actor) {
      if (manager.equals(actor)) return Set.of("sales", "other");
      return outsider.equals(actor) ? Set.of() : Set.of("sales");
    }
    public boolean canRead(Actor actor, String org) { return readableOrganizations(actor).contains(org); }
    public boolean canMaintain(Actor actor, String org) { return manager.equals(actor) && canRead(actor, org); }
    public boolean canImport(Actor actor, String org, CustomerCard.Type type) { return canMaintain(actor, org); }
    public void requireMaintain(Actor actor, String org) {
      if (!canMaintain(actor, org)) throw new AccessDenied();
    }
  };

  private static CustomerCard customer(String org, boolean enabled, long version) {
    return new CustomerCard("c1", "客户", org, null, null, null, null, null, enabled, version);
  }

  @Test
  void recommendsOnlyActiveCompaniesInTheContractAndCrmScope() {
    try (var client = MongoClients.create(System.getenv("MAILUO_DIRECTORY_TEST_MONGO"))) {
      var db = client.getDatabase("mailuo_qa_company_suggestion_" + UUID.randomUUID().toString().replace("-", ""));
      try {
        var store = new MongoCustomers(db);
        store.insert(new CustomerCard("correct", "样本设备公司", "sales", null, null, null, null, null, true, 0));
        store.insert(new CustomerCard("disabled", "样本设备公同", "sales", null, null, null, null, null, false, 0));
        store.insert(new CustomerCard("outside-contract-scope", "样本设备公同", "other", null, null, null, null, null, true, 0));
        var customers = new CrmCustomers(store, null, id -> true, access, id -> false, clock);
        var names = List.of("样本设备公同");
        assertEquals(List.of("disabled"), customers.exactNames(reader,names,8).stream().map(CustomerCard::id).toList());
        assertEquals(List.of("correct"), customers.exactNames(reader,List.of("CORRECT"),8).stream().map(CustomerCard::id).toList());
        assertTrue(customers.exactNames(outsider,names,8).isEmpty());
        assertEquals("correct", customers.suggestCompany(manager, names, Set.of("sales")).orElseThrow().id());
        assertEquals("correct", customers.suggestCompany(reader, names, Set.of("sales", "other")).orElseThrow().id());
        assertTrue(customers.suggestCompany(outsider, names, Set.of("sales", "other")).isEmpty());
      } finally {
        db.drop();
      }
    }
  }

  private static CommercialWorkforce workforce(MongoDatabase db, MongoDirectory directory, Clock clock) {
    return new CommercialWorkforce(directory, new MongoReferences(db), adminAccess(), new MongoCommercialStaff(db), clock);
  }

  private static ResourceAccess adminAccess() {
    return new ResourceAccess() {
      public boolean permits(Actor actor, String action, String org, String id) { return actor.superAdmin(); }
      public void require(Actor actor, String action, String org, String id) {
        if (!permits(actor, action, org, id)) throw new AccessDenied();
      }
    };
  }

  private static CustomerRelationships relationships(CustomerDirectory customers, MongoCustomerRelationships links,
      MongoContractRegister register, CrmPositionAccess access, CommercialWorkforce workforce, MongoDirectory directory) {
    var contracts = new ContractManagement(register, customers, access, adminAccess(), (actor, labels) -> false, null, null);
    return new CustomerRelationships(customers, links, contracts, access, workforce, new MarketCustomers(links, workforce, directory));
  }

  @Test
  void readableNumbersBackfillAndReplayWithoutChangingCustomerKeys() {
    try (var client = MongoClients.create(System.getenv("MAILUO_DIRECTORY_TEST_MONGO"))) {
      var db = client.getDatabase("mailuo_qa_customer_number_" + UUID.randomUUID().toString().replace("-", ""));
      try {
        var oldCompany = "import-" + UUID.randomUUID();
        var oldPerson = UUID.randomUUID().toString();
        var records = db.getCollection("directory_customers");
        for (var id : List.of("C-000001", oldCompany, oldPerson)) {
          records.insertOne(new Document("_id", id).append("name", "客户").append("organizationId", "sales")
              .append("enabled", true).append("version", 3L)
              .append("type", id.equals(oldPerson) ? "PERSON" : "COMPANY")
              .append("companyId", id.equals(oldPerson) ? oldCompany : null));
        }
        var store = new MongoCustomers(db);
        assertEquals("C-000001", store.findActive("C-000001").orElseThrow().customerNumber());
        assertEquals("C-000002", store.findActive(oldCompany).orElseThrow().customerNumber());
        assertEquals("P-000001", store.findActive(oldPerson).orElseThrow().customerNumber());
        assertEquals(oldCompany, store.findActive(oldPerson).orElseThrow().companyId());
        assertEquals(3, store.findActive(oldPerson).orElseThrow().version());
        assertEquals(oldCompany, store.findActiveByNumber("C-000002").orElseThrow().id());
        assertEquals(List.of(oldCompany), store.matchCompanies(Set.of("sales"), "C-000002", 10)
            .stream().map(CustomerCard::id).toList());
        var scopes = new Scopes(Set.of("sales"), Set.of());
        var search = new Search("P-000001", null, null, false);
        assertEquals(List.of(oldPerson), store.search(scopes, search, 0, 10).stream().map(CustomerCard::id).toList());

        var incoming = new CustomerCard(UUID.randomUUID().toString(), "新客户", "sales", null,
            null, null, null, null, true, 0);
        var first = store.insert(incoming, "operation", manager.employeeId()).saved();
        assertEquals("C-000003", first.customerNumber());
        var mapper = JsonMapper.builder().build();
        var json = mapper.valueToTree(first);
        assertEquals("C-000003", json.get("customerNumber").asString());
        assertNull(mapper.treeToValue(json, CustomerCard.class).customerNumber());
        var restarted = new MongoCustomers(db);
        assertEquals(first, restarted.findCreation("operation", manager.employeeId(), incoming).orElseThrow().saved());
        assertEquals("C-000002", restarted.findActive(oldCompany).orElseThrow().customerNumber());
        assertThrows(IllegalStateException.class,
            () -> restarted.insert(new CustomerCard("C-000002", "新客户", "sales", null, null, null, null, null, true, 0)));

        var directory = new MongoDirectory(db);
        new DirectoryEditor(directory, clock).ensureOrganization("sales", "销售", null);
        var customers = new CrmCustomers(restarted, directory, id -> true, access, id -> false, clock);
        var imports = new CustomerImports(customers, restarted, access);
        var batch = new CustomerImports.Batch(CustomerCard.Type.PERSON, "sales", List.of(
            new CustomerImports.Row(2, null, "批量导入客户", "C-000002", null, null, null, List.of(), oldCompany)));
        var preview = imports.handle(manager, batch, false).getFirst();
        assertEquals(CustomerImports.Status.READY, preview.status());
        assertNull(preview.customerNumber());
        var saved = imports.handle(manager, batch, true).getFirst();
        assertEquals(CustomerImports.Status.IMPORTED, saved.status());
        assertEquals("P-000002", saved.customerNumber());
        assertEquals(oldCompany, restarted.findActive(saved.customerId()).orElseThrow().companyId());
        var replay = imports.handle(manager, batch, true).getFirst();
        assertEquals(CustomerImports.Status.ALREADY_IMPORTED, replay.status());
        assertEquals(saved.customerNumber(), replay.customerNumber());
      } finally {
        db.drop();
      }
    }
  }

  @Test
  void creationReplayRequiresOriginalOperationAndReturnsFirstCardAfterEditAndDeletion() {
    try (var client = MongoClients.create(System.getenv("MAILUO_DIRECTORY_TEST_MONGO"))) {
      var db = client.getDatabase("mailuo_qa_customer_replay_" + UUID.randomUUID().toString().replace("-", ""));
      try {
        var directory = new MongoDirectory(db);
        new DirectoryEditor(directory, clock).ensureOrganization("sales", "销售", null);
        var store = new MongoCustomers(db);
        var customers = new CrmCustomers(store, directory, id -> true, access, id -> false, clock);
        var original = customer("sales", true, 0);
        assertThrows(IllegalStateException.class, () -> customers.committedCreation(manager, original, "step-1"));
        assertTrue(store.findActive(original.id()).isEmpty());
        var first = customers.create(manager, original, "step-1");
        var restarted = new CrmCustomers(new MongoCustomers(db), directory, id -> true, access, id -> false, clock);
        restarted.update(manager, original.id(), customer("sales", false, 1));
        assertEquals(first, restarted.create(manager, original, "step-1"));
        assertEquals(first, restarted.committedCreation(manager, original, "step-1"));
        assertFalse(store.findActive(original.id()).orElseThrow().enabled());
        assertThrows(IllegalStateException.class, () -> restarted.create(manager, original, "other-run"));
        assertThrows(IllegalStateException.class, () -> restarted.create(manager, customer("sales", false, 0), "step-1"));
        var other = new CustomerCard("c2","另一客户","sales",null,null,null,null,null,true,0);
        assertThrows(IllegalStateException.class, () -> restarted.create(manager, other, "step-1"));
        assertThrows(IllegalStateException.class, () -> store.findCreation("step-1", "other-employee", original));
        assertThrows(AccessDenied.class, () -> restarted.committedCreation(reader, original, "step-1"));
        restarted.delete(manager, original.id(), 2);
        assertEquals(first, restarted.committedCreation(manager, original, "step-1"));
        assertTrue(store.findActive(original.id()).isEmpty());
        restarted.create(manager, other);
        assertThrows(IllegalStateException.class, () -> restarted.create(manager, other, "new-run"));
      } finally { db.drop(); }
    }
  }

  @Test
  void departmentCandidatesAndTypedEdgesUseCurrentAppointmentsAndProtectBothEndpoints() {
    try (var client = MongoClients.create(System.getenv("MAILUO_DIRECTORY_TEST_MONGO"))) {
      var db = client.getDatabase("mailuo_qa_customer_graph_" + UUID.randomUUID().toString().replace("-", ""));
      try {
        var directory = new MongoDirectory(db);
        var editor = new DirectoryEditor(directory, clock);
        for (var org : List.of("sales", "other")) {
          editor.ensureOrganization(org, org, null);
          editor.ensurePosition(org, org, org);
        }
        var now = clock.instant();
        for (var id : List.of("A", "B", "C", "D", "E", "F", "G")) editor.ensurePerson(id, "员工" + id);
        editor.appoint("A", "sales", now, now.plusSeconds(1));
        editor.startAppointment("B", "other", now);
        editor.startAppointment("B", "sales", now);
        editor.startAppointment("C", "other", now);
        editor.appoint("D", "sales", now.minusSeconds(3), now);
        editor.startAppointment("E", "sales", now.plusMillis(1));
        editor.startAppointment("F", "sales", now);
        directory.startOffboarding("F", now);
        editor.startAppointment("G", "sales", now);
        directory.finishOffboarding("G");

        var links = new MongoCustomerRelationships(db);
        var register = new MongoContractRegister(db);
        var customers = new CrmCustomers(new MongoCustomers(db), directory, id -> true, access,
            id -> links.hasPeople(id) || register.hasContracts(id), clock);
        var relationships = relationships(customers, links, register, access, workforce(db, directory, clock), directory);
        var contracts = new ContractRegistration(register, customers, access);
        customers.create(manager, customer("sales", true, 0));
        assertEquals(0, relationships.read(reader, "c1").version());
        assertEquals(List.of("A", "B"), relationships.assignees(manager, "c1", "").stream()
            .map(CustomerGraph.Person::id).toList());
        assertEquals(List.of(new CustomerGraph.Person("B", "员工B")), relationships.assignees(manager, "c1", "b"));
        assertTrue(relationships.assignees(manager, "c1", ".*").isEmpty());
        assertThrows(AccessDenied.class, () -> relationships.assignees(reader, "c1", ""));
        assertThrows(CustomerDirectory.Missing.class, () -> relationships.read(outsider, "c1"));

        for (var excluded : List.of("C", "D", "E", "F", "G", "missing"))
          assertThrows(IllegalArgumentException.class, () -> relationships.replace(manager, "c1", 0L, excluded, List.of()));
        assertThrows(IllegalArgumentException.class, () -> relationships.replace(manager, "c1", 0L, "A", List.of("A")));
        assertThrows(AccessDenied.class, () -> relationships.replace(reader, "c1", 0L, "A", List.of()));
        var graph = relationships.replace(manager, "c1", 0L, "A", List.of("B"));
        assertEquals(1, graph.version());
        assertTrue(graph.nodes().contains(new CustomerGraph.Node(CustomerGraph.NodeType.PERSON, "A", "员工A", true)));
        assertEquals(List.of(
            new CustomerGraph.Edge(CustomerGraph.EdgeType.OWNER, CustomerGraph.NodeType.PERSON, "A", CustomerGraph.NodeType.CUSTOMER, "c1"),
            new CustomerGraph.Edge(CustomerGraph.EdgeType.COLLABORATOR, CustomerGraph.NodeType.PERSON, "B", CustomerGraph.NodeType.CUSTOMER, "c1")
        ), graph.edges());
        assertThrows(IllegalStateException.class, () -> relationships.replace(manager, "c1", 0L, null, List.of()));
        assertThrows(IllegalStateException.class, () -> links.checkPersonDeletion("B"));
        assertThrows(IllegalStateException.class, () -> customers.delete(manager, "c1", 1));
        assertThrows(IllegalStateException.class, () -> customers.update(manager, "c1", customer("other", true, 1)));
        var laterClock = Clock.fixed(now.plusSeconds(1), ZoneOffset.UTC);
        var later = relationships(customers, links, register, access, workforce(db, directory, laterClock), directory);
        directory.startOffboarding("B", now);
        var stale = later.read(reader, "c1");
        assertEquals(graph.edges(), stale.edges());
        assertEquals(graph.version(), stale.version());
        for (var id : List.of("A", "B"))
          assertTrue(stale.nodes().contains(new CustomerGraph.Node(CustomerGraph.NodeType.PERSON, id, "员工" + id, false)));
        assertThrows(IllegalArgumentException.class, () -> later.replace(manager, "c1", 1L, "A", List.of("B")));
        var assigned = later.replace(manager, "c1", 1L, "E", List.of());
        assertEquals(List.of(new CustomerGraph.Node(CustomerGraph.NodeType.CUSTOMER, "c1", "客户", null),
            new CustomerGraph.Node(CustomerGraph.NodeType.PERSON, "E", "员工E", true)), assigned.nodes());
        assertEquals(3, later.replace(manager, "c1", 2L, null, List.of()).version());
        assertFalse(links.hasPeople("c1"));
        assertDoesNotThrow(() -> links.checkPersonDeletion("B"));
        assertThrows(IllegalStateException.class, () -> relationships.replace(manager, "c1", 1L, null, List.of()));

        assertThrows(AccessDenied.class, () -> contracts.create(reader, "c1", "S-1", "销售合同", "c1", 0L));
        var saved = contracts.create(manager, "c1", "S-1", "销售合同", "c1", 0L);
        assertEquals(saved, contracts.create(manager, "c1", "S-1", "销售合同", "c1", 0L));
        assertThrows(IllegalStateException.class, () -> contracts.create(manager, "other", "S-1", "销售合同", "c1", 0L));
        assertThrows(IllegalStateException.class, () -> contracts.create(manager, "c1", "S-2", "销售合同", "c1", 0L));
        assertThrows(IllegalArgumentException.class, () -> contracts.create(manager, "other", "S-2", "销售合同", "c1", 1L));
        assertThrows(CustomerDirectory.Missing.class, () -> contracts.create(manager, "other", "S-2", "销售合同", "unknown", 0L));
        assertEquals(saved, contracts.find(reader, "c1").orElseThrow());
        assertTrue(contracts.find(outsider, "c1").isEmpty());
        assertTrue(contracts.find(outsider, "unknown").isEmpty());
        var withContract = relationships.read(reader, "c1");
        assertEquals(3, withContract.version());
        assertEquals(List.of(new CustomerGraph.Edge(CustomerGraph.EdgeType.CONTRACT,
            CustomerGraph.NodeType.CUSTOMER, "c1", CustomerGraph.NodeType.CONTRACT, "c1")), withContract.edges());
        assertTrue(withContract.nodes().contains(new CustomerGraph.Node(CustomerGraph.NodeType.CONTRACT, "c1", "销售合同", null)));
        assertThrows(IllegalStateException.class, () -> customers.delete(manager, "c1", 1));
        customers.update(manager, "c1", customer("sales", false, 1));
        assertEquals(withContract, relationships.read(reader, "c1"));
        assertThrows(IllegalStateException.class, () -> contracts.create(manager, "other", "S-2", "停用登记", "c1", 0L));
        assertThrows(IllegalStateException.class, () -> relationships.replace(manager, "c1", 3L, "A", List.of()));
      } finally {
        db.drop();
      }
    }
  }

  @Test
  void crossDepartmentMarketAssignmentUsesCurrentDutiesAndOnlyExposesAssignedSummaries() {
    try (var client = MongoClients.create(System.getenv("MAILUO_DIRECTORY_TEST_MONGO"))) {
      var db = client.getDatabase("mailuo_qa_market_links_" + UUID.randomUUID().toString().replace("-", ""));
      try {
        var directory = new MongoDirectory(db);
        var editor = new DirectoryEditor(directory, clock);
        var workforce = workforce(db, directory, clock);
        var register = new MongoContractRegister(db);
        var links = new MongoCustomerRelationships(db);
        var customers = new CrmCustomers(new MongoCustomers(db), directory, id -> true, workforce, links::hasPeople, clock);
        var relationships = relationships(customers, links, register, workforce, workforce, directory);
        var market = new MarketCustomers(links, workforce, directory);
        var admin = new Actor("admin", true);
        var marketer = new Actor("MKT-A");
        var colleague = new Actor("MKT-B");
        var start = clock.instant().minusSeconds(5);
        for (var org : List.of("sales", "market")) {
          editor.ensureOrganization(org, org.equals("sales") ? "商务部" : "市场部", null);
          editor.ensurePosition(org, org, org);
        }
        editor.ensurePosition("market-support", "普通岗位", "market");
        editor.ensurePerson(manager.employeeId(), "商务");
        editor.startAppointment(manager.employeeId(), "sales", start);
        editor.ensurePerson(marketer.employeeId(), "市场甲");
        editor.startAppointment(marketer.employeeId(), "market", start);
        editor.startAppointment(marketer.employeeId(), "market-support", start);
        editor.ensurePerson(colleague.employeeId(), "市场乙");
        editor.startAppointment(colleague.employeeId(), "market", start);
        editor.ensurePerson("ordinary", "异部普通人员");
        editor.startAppointment("ordinary", "market-support", start);
        workforce.configure(admin, "sales", 0, Set.of(Capability.CUSTOMER_MAINTAINER));
        workforce.configure(admin, "market", 0, Set.of(Capability.MARKETING));

        assertEquals(Map.of("market", "market"), workforce.currentPositions(marketer));
        assertEquals(List.of("market"), workforce.context(marketer).marketPositionIds());
        customers.create(manager, customer("sales", true, 0));
        customers.create(manager, new CustomerCard("c2", "客户B", "sales", null, "联系人", "555", null, null, true, 0));
        assertEquals(List.of(manager.employeeId()), relationships.assignees(manager, "c1", "").stream().map(CustomerGraph.Person::id).toList());
        assertTrue(relationships.assignees(manager, "c1", "市场").isEmpty());
        assertTrue(relationships.assignees(manager, "c1", "MKT-").isEmpty());
        assertTrue(relationships.assignees(manager, "c1", ".*").isEmpty());
        assertTrue(relationships.assignees(manager, "c1", "ordinary").isEmpty());
        for (var query : List.of("mkt-a", "市场甲"))
          assertEquals(List.of(new CustomerGraph.Person("MKT-A", "市场甲")), relationships.assignees(manager, "c1", query));
        assertThrows(IllegalArgumentException.class, () -> relationships.replace(manager, "c1", 0L, "ordinary", List.of()));
        relationships.replace(manager, "c1", 0L, "MKT-A", List.of());
        relationships.replace(manager, "c2", 0L, manager.employeeId(), List.of("MKT-A"));
        var owner = new Customer("c1", "客户", CustomerGraph.EdgeType.OWNER, "sales", "商务部");
        var collaborator = new Customer("c2", "客户B", CustomerGraph.EdgeType.COLLABORATOR, "sales", "商务部");
        assertEquals(List.of(owner, collaborator), market.assigned(marketer, "", 0, 2));
        assertEquals(List.of(collaborator), market.assigned(marketer, "客户", 1, 1));
        assertEquals(List.of(owner), market.assigned(marketer, "C1", 0, 10));
        assertEquals(collaborator, market.requireAssigned(marketer, "c2"));
        assertTrue(market.assigned(colleague, "", 0, 10).isEmpty());
        for (var id : List.of("missing", "c1"))
          assertThrows(CustomerDirectory.Missing.class, () -> market.requireAssigned(colleague, id));
        assertThrows(CustomerDirectory.Missing.class, () -> customers.requireReadable(marketer, "c1"));
        assertThrows(CustomerDirectory.Missing.class, () -> relationships.read(marketer, "c1"));
        register.register(new ContractRecord("draft", "NO1", "限制材料", "c2", 1), "sales");
        var peopleGraph = relationships.readAssigned(marketer, "c2");
        assertEquals(List.of(new CustomerGraph.Node(CustomerGraph.NodeType.CUSTOMER, "c2", "客户B", null),
            new CustomerGraph.Node(CustomerGraph.NodeType.PERSON, manager.employeeId(), "商务", null),
            new CustomerGraph.Node(CustomerGraph.NodeType.PERSON, "MKT-A", "市场甲", null)), peopleGraph.nodes());
        assertEquals(List.of(CustomerGraph.EdgeType.OWNER, CustomerGraph.EdgeType.COLLABORATOR),
            peopleGraph.edges().stream().map(CustomerGraph.Edge::type).toList());
        assertThrows(CustomerDirectory.Missing.class, () -> relationships.readAssigned(colleague, "c2"));
        customers.update(manager, "c1", customer("sales", false, 1));
        assertEquals(List.of(collaborator), market.assigned(marketer, "", 0, 2));
        assertThrows(CustomerDirectory.Missing.class, () -> market.requireAssigned(marketer, "c1"));
        relationships.replace(manager, "c2", 1L, "MKT-B", List.of());
        assertTrue(market.assigned(marketer, "", 0, 2).isEmpty());
        assertThrows(CustomerDirectory.Missing.class, () -> market.requireAssigned(marketer, "c2"));
        assertThrows(CustomerDirectory.Missing.class, () -> relationships.readAssigned(marketer, "c2"));
        editor.endAppointment(colleague.employeeId(), "market", start, clock.instant());
        assertThrows(AccessDenied.class, () -> market.requireAssigned(colleague, "c2"));
        assertTrue(relationships.read(manager, "c2").nodes().contains(new CustomerGraph.Node(CustomerGraph.NodeType.PERSON,
            "MKT-B", "市场乙", false)));
        relationships.replace(manager, "c2", 2L, "MKT-A", List.of());
        workforce.configure(admin, "market", 1, Set.of());
        assertTrue(workforce.context(marketer).marketPositionIds().isEmpty());
        assertTrue(relationships.assignees(manager, "c2", "市场甲").isEmpty());
        assertThrows(IllegalArgumentException.class, () -> relationships.replace(manager, "c2", 3L, "MKT-A", List.of()));
        assertThrows(AccessDenied.class, () -> market.assigned(marketer, "", 0, 10));
        workforce.configure(admin, "market", 2, Set.of(Capability.MARKETING));
        assertEquals("c2", market.requireAssigned(marketer, "c2").id());
        directory.startOffboarding(marketer.employeeId(), clock.instant());
        assertTrue(workforce.currentPositions(marketer).isEmpty());
        assertTrue(relationships.assignees(manager, "c2", "mkt-a").isEmpty());
        assertThrows(AccessDenied.class, () -> market.requireAssigned(marketer, "c2"));
      } finally {
        db.drop();
      }
    }
  }
}
