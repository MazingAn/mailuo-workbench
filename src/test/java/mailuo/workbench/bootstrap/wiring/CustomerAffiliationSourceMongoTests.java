package mailuo.workbench.bootstrap.wiring;

import static org.junit.jupiter.api.Assertions.*;

import com.mongodb.client.*;
import java.time.Clock;
import java.util.*;
import mailuo.workbench.ai.conversation.adapter.out.mongo.MongoAgentConversations;
import mailuo.workbench.ai.conversation.api.ResourceContext.*;
import mailuo.workbench.ai.conversation.api.RecordField;
import mailuo.workbench.ai.conversation.application.*;
import mailuo.workbench.business.contracts.adapter.out.mongo.MongoContractRegister;
import mailuo.workbench.business.contracts.api.ContractFile.Material;
import mailuo.workbench.business.contracts.api.ContractLifecycle.Snapshot;
import mailuo.workbench.business.contracts.api.ContractPermissions;
import mailuo.workbench.business.contracts.api.ContractRecord;
import mailuo.workbench.business.contracts.application.*;
import mailuo.workbench.bootstrap.http.AgentConversationController;
import mailuo.workbench.business.crm.adapter.out.mongo.*;
import mailuo.workbench.business.crm.api.CustomerCard;
import mailuo.workbench.business.crm.application.*;
import mailuo.workbench.business.workforce.adapter.out.mongo.MongoCommercialStaff;
import mailuo.workbench.business.workforce.application.*;
import mailuo.workbench.platform.directory.adapter.out.mongo.MongoDirectory;
import mailuo.workbench.platform.directory.application.DirectoryEditor;
import mailuo.workbench.platform.identity.api.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.mock.web.MockHttpServletRequest;
import tools.jackson.databind.json.JsonMapper;

@EnabledIfEnvironmentVariable(named = "MAILUO_DIRECTORY_TEST_MONGO", matches = ".+")
class CustomerAffiliationSourceMongoTests {
  private final Actor reader = new Actor("qa-reader");
  private final Set<String> grants = new HashSet<>(Set.of("customers.person.read", "customers.company.read"));
  private final Clock clock = Clock.systemUTC();
  private final Ref person = new Ref("CUSTOMER", "person");
  private final JsonMapper json = JsonMapper.builder().build();
  private MongoClient client;
  private MongoDatabase db;
  private MongoCustomers store;
  private MongoContractRegister contracts;
  private ContractRegisterAnswerSource signedDates;
  private ResourceContexts resources;

  @BeforeEach void open() {
    client = MongoClients.create(System.getenv("MAILUO_DIRECTORY_TEST_MONGO"));
    db = client.getDatabase("mailuo_qa_customer_affiliation_" + UUID.randomUUID().toString().replace("-", ""));
    var directory = new MongoDirectory(db);
    var editor = new DirectoryEditor(directory, clock);
    editor.ensureOrganization("sales", "客户服务组", null);
    editor.ensurePerson(reader.employeeId(), "核对员工");
    var permissions = new ResourceAccess() {
      public boolean permits(Actor actor, String action, String org, String owner) {
        return reader.equals(actor) && "sales".equals(org) && grants.contains(action);
      }
      public void require(Actor actor, String action, String org, String owner) {
        if (!permits(actor, action, org, owner)) throw new AccessDenied();
      }
    };
    var duties = new CommercialWorkforce(directory, null, permissions, new MongoCommercialStaff(db), clock);
    store = new MongoCustomers(db);
    var customers = new CrmCustomers(store, directory, key -> true, duties, null, clock);
    var relations = new CustomerRelationships(customers, new MongoCustomerRelationships(db), null, duties, duties, null);
    var history = new CustomerFollowUpHistory(customers, duties, directory, null, clock);
    var provider = new ResourceContextConfiguration().customerResourceProvider(customers, relations, history, null,
        directory, json, null);
    contracts = new MongoContractRegister(db);
    var management = new ContractManagement(contracts,customers,duties,permissions,(a,labels)->true,null,null);
    var prices = new ContractAmountRegister(contracts,management,reader::equals);
    var contractSource = new ResourceContextConfiguration().contractResourceProvider(management,null,null,json,null);
    signedDates = new ContractRegisterAnswerSource(new LatestSignedContracts(contracts,management,reader::equals),null,null);
    resources = new ResourceContexts(List.of(provider,contractSource,signedDates,new MaximumContractAmountSource(prices,customers)), clock);
    store.insert(company("示例制造厂", "单位档案专有备注", 0));
    store.insert(new CustomerCard(person.id(), "示例联系人", "sales", null, "其他联系人", "13800000000", "private@example.test", "访谈及备注样本",
        true, 0, CustomerCard.Type.PERSON, "qa-company"));
  }

  @Test void identityFieldDeliversVerbatimCanonicalWorkFieldsAndRechecksOnlyTheirFacts() {
    var field = RecordField.CUSTOMER_IDENTITY;
    var summary = resources.field(reader,person,field).orElseThrow();
    assertEquals("客户标准名称：示例联系人\n客户编号：person\n客户类型：自然人客户\n管理部门：客户服务组\n归口单位：示例制造厂",summary.text());
    assertTrue(summary.dependencies().isEmpty());
    var proof = ResourceContexts.fieldEvidence(summary,field);
    assertEquals(summary.text(),resources.resolve(reader,List.of(proof)).resources().getFirst().text());
    var chats = new AgentConversations(new MongoAgentConversations(db),clock);
    var chat = chats.create(reader.employeeId(),"核对字段");
    chats.append(reader.employeeId(),chat.id(),UUID.randomUUID().toString(),null,"查客户身份",summary.text(),null,List.of(person,proof));
    var reopened = new AgentConversationController(new AgentConversations(new MongoAgentConversations(db),clock),Actor::new,null,resources,null);
    var req = new MockHttpServletRequest();
    req.addHeader("Authorization","Bearer " + reader.employeeId());
    store.update(new CustomerCard(person.id(),"示例联系人","sales",null,null,"13900000000",null,"修改无关备注",
        true,1,CustomerCard.Type.PERSON,"qa-company"));
    assertEquals(summary.text(),reopened.get(req,chat.id()).turns().getFirst().response());
    grants.remove("customers.company.read");
    assertEquals(1,reopened.get(req,chat.id()).hiddenTurns());
    assertTrue(resources.field(reader,person,field).orElseThrow().text().endsWith("归口单位：当前不可读取"));
    grants.add("customers.company.read");
    store.update(company("示例西安测试院","内部备注",1));
    assertTrue(resources.field(reader,person,field).orElseThrow().text().endsWith("归口单位：示例西安测试院"));
    assertEquals(1,reopened.get(req,chat.id()).hiddenTurns());
    store.update(new CustomerCard(person.id(),"示例联系人","sales",null,null,null,null,null,true,2,CustomerCard.Type.PERSON,null));
    assertTrue(resources.field(reader,person,field).orElseThrow().text().endsWith("归口单位：未登记"));
    grants.remove("customers.person.read");
    assertThrows(AgentConversations.Missing.class,() -> resources.field(reader,person,field));
  }

  private void contract(String id, String customer, String date, String currency, String amount) {
    var released = new Material(1,amount,currency,"登记材料",null,null,null,null,date);
    contracts.registerIntake(new ContractRecord(id,"HT-" + id,"样本合同" + id,customer,1),"sales",
        released,Snapshot.unrecorded(date));
    contracts.save(contracts.state(id).orElseThrow(),"sales",new Material(2,amount,currency,"下一版本",null,null,null,null,date),released);
  }

  @Test void onlyAnAttestedSingleContractCanSupplyTheReadableSigningCustomer() {
    grants.addAll(Set.of(ContractPermissions.ORIGINAL,ContractPermissions.FINANCE));
    contract("a",person.id(),"2026-03-03","CNY","130");
    contract("b","qa-company","2026-02-02","CNY","80");
    var root = new Ref("CONTRACT","a");
    var origin = ResourceContexts.primaryEvidence(resources.primary(reader,root));
    var period = new Ref("CONTRACT_AMOUNT_RANK","maximum/2026");
    var ranking = ResourceContexts.primaryEvidence(resources.primary(reader,period));
    var query = new ContractRegisterQuestion(false,false,"2026");
    var latest = signedDates.answer(reader,query).label().reference();
    for (var sources : List.of(List.of(root,origin),List.of(origin),List.of(latest),List.of(ranking))) {
      var result = resources.relatedCustomer(reader,sources).orElseThrow(() -> new AssertionError("查不到该来源的登记客户 " + sources));
      assertEquals(person,result.customer());
      assertEquals(sources.size()+1,result.references().size());
      assertEquals(result.references(),resources.authorized(reader,result.references()));
      assertFalse(resources.resolve(reader,List.of(result.references().getLast())).resources().getFirst().text().contains("130"));
    }
    assertTrue(resources.relatedCustomer(reader,List.of(root)).isEmpty());
    assertTrue(resources.relatedCustomer(reader,List.of(root,ranking)).isEmpty());
    assertTrue(resources.relatedCustomer(reader,List.of(new Ref(ranking.kind(),ranking.id()+"x"))).isEmpty());
    var saved = resources.relatedCustomer(reader,List.of(latest)).orElseThrow();
    grants.remove("customers.person.read");
    assertTrue(resources.relatedCustomer(reader,List.of(latest)).isEmpty());
    assertFalse(resources.authorized(reader,saved.references()).containsAll(saved.references()));
    grants.add("customers.person.read");
    contract("c","qa-company","2026-03-03","CNY","130");
    assertTrue(resources.relatedCustomer(reader,List.of(latest)).isEmpty());
    assertTrue(resources.relatedCustomer(reader,List.of(ranking)).isEmpty());
    assertTrue(resources.relatedCustomer(reader,List.of(signedDates.answer(reader,query).label().reference())).isEmpty());
    assertTrue(resources.relatedCustomer(reader,List.of(ResourceContexts.primaryEvidence(resources.primary(reader,period)))).isEmpty());
  }

  @Test void aChangeOfSigningCustomerHidesTheDerivedAnswerEvenWhenBothCustomerNamesMatch() {
    grants.add(ContractPermissions.ORIGINAL);
    contract("a",person.id(),"2026-03-03","CNY","130");
    var first = signedDates.answer(reader,new ContractRegisterQuestion(false,false,"2026")).label().reference();
    var relation = resources.relatedCustomer(reader,List.of(first)).orElseThrow();
    var card = resources.field(reader,relation.customer(),RecordField.CUSTOMER_IDENTITY).orElseThrow();
    var refs = new ArrayList<>(relation.references());
    refs.add(relation.customer());
    refs.add(ResourceContexts.fieldEvidence(card,RecordField.CUSTOMER_IDENTITY));
    var chats = new AgentConversations(new MongoAgentConversations(db),clock);
    var chat = chats.create(reader.employeeId(),"核对合同签约客户");
    chats.append(reader.employeeId(),chat.id(),UUID.randomUUID().toString(),null,"核对合同的签约客户",card.text(),null,refs);
    var reopen = new AgentConversationController(chats,Actor::new,null,resources,null);
    var req = new MockHttpServletRequest();
    req.addHeader("Authorization","Bearer " + reader.employeeId());
    assertEquals(0,reopen.get(req,chat.id()).hiddenTurns());
    store.insert(new CustomerCard("another-person","示例联系人","sales",null,null,null,null,null,true,0,CustomerCard.Type.PERSON,null));
    // Simulate correction of a legacy registration. Both CRM rows and the signed-date answer stay readable.
    db.getCollection("contract_register").updateOne(com.mongodb.client.model.Filters.eq("_id","a"),
        com.mongodb.client.model.Updates.set("customerId","another-person"));
    assertEquals(List.of(first,person),resources.authorized(reader,List.of(first,person)));
    assertTrue(reopen.get(req,chat.id()).turns().isEmpty());
    var fresh = resources.relatedCustomer(reader,List.of(first)).orElseThrow();
    assertEquals(new Ref("CUSTOMER","another-person"),fresh.customer());
    assertNotEquals(relation.references().getLast(),fresh.references().getLast());
  }

  @Test void multipleCurrenciesCannotSupplyOneSigningCustomerEvenWhenEachCurrencyHasOneWinner() {
    grants.addAll(Set.of(ContractPermissions.ORIGINAL,ContractPermissions.FINANCE));
    contract("x",person.id(),"2026-03-03","USD","130");
    contract("y","qa-company","2026-02-02","CNY","180");
    var summary = resources.primary(reader,new Ref("CONTRACT_AMOUNT_RANK","maximum"));
    assertTrue(summary.text().contains("台账含多种币种"));
    var ranking = ResourceContexts.primaryEvidence(summary);
    assertTrue(resources.relatedCustomer(reader,List.of(ranking)).isEmpty());
  }

  private CustomerCard company(String name, String note, long version) {
    return new CustomerCard("qa-company", name, "sales", null, null, null, null, note, true, version, CustomerCard.Type.COMPANY, null);
  }

  @AfterEach void clean() {
    try { if (db != null) db.drop(); } finally { if (client != null) client.close(); }
  }

  @Test void primaryNamesOnlyAnAuthorizedCompanyAndDistinguishesAnAbsentLink() {
    var primary = resources.primary(reader, person);
    assertEquals("示例制造厂", json.readTree(primary.text()).get("归口单位").asString());
    assertTrue(primary.dependencies().isEmpty());
    assertFalse(primary.text().contains("单位档案专有备注"));
    assertFalse(primary.text().contains("qa-company"));
    var evidence = ResourceContexts.primaryEvidence(primary);
    assertEquals(primary.text(), resources.resolve(reader, List.of(evidence)).resources().getFirst().text());
    store.insert(new CustomerCard("unaffiliated", "未归口样本", "sales", null, null, null, null, null,
        true, 0, CustomerCard.Type.PERSON, null));
    var independent = resources.primary(reader, new Ref("CUSTOMER", "unaffiliated"));
    assertEquals("未登记", json.readTree(independent.text()).get("归口单位").asString());
    grants.remove("customers.company.read");
    var restricted = resources.primary(reader, person);
    assertEquals("当前不可读取", json.readTree(restricted.text()).get("归口单位").asString());
    assertFalse(restricted.text().contains("示例制造厂"));
    assertFalse(restricted.text().contains("qa-company"));
    assertTrue(resources.authorized(reader, List.of(evidence)).isEmpty());
    assertEquals(independent, resources.primary(reader, new Ref("CUSTOMER", "unaffiliated")));
  }

  @Test void storedAnswerRechecksCompanyNameAndPermissionIndependentlyOfThePersonRecord() {
    var snapshot = resources.primary(reader, person);
    var evidence = ResourceContexts.primaryEvidence(snapshot);
    var chats = new AgentConversations(new MongoAgentConversations(db), clock);
    var chat = chats.create(reader.employeeId(), "核对归口单位");
    chats.append(reader.employeeId(), chat.id(), UUID.randomUUID().toString(), null, "核对归口", "示例制造厂",
        null, List.of(person, evidence));
    var reopened = new AgentConversationController(new AgentConversations(new MongoAgentConversations(db), clock),
        Actor::new, null, resources, null);
    var request = new MockHttpServletRequest();
    request.addHeader("Authorization", "Bearer " + reader.employeeId());
    assertEquals(0, reopened.get(request, chat.id()).hiddenTurns());
    store.update(company("示例制造厂", "不影响公开名称的其他备注", 1));
    assertEquals(0, reopened.get(request, chat.id()).hiddenTurns());
    grants.remove("customers.company.read");
    assertEquals(1, reopened.get(request, chat.id()).hiddenTurns());
    assertEquals(List.of(person), resources.authorized(reader, List.of(person, evidence)));
    grants.add("customers.company.read");
    store.update(company("示例制造研究院", "单位内部", 2));
    assertEquals(1, reopened.get(request, chat.id()).hiddenTurns());
    assertTrue(reopened.get(request, chat.id()).turns().isEmpty());
    assertEquals("示例制造研究院", json.readTree(resources.primary(reader, person).text()).get("归口单位").asString());
  }
}
