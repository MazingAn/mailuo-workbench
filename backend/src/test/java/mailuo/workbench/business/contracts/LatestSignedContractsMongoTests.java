package mailuo.workbench.business.contracts;

import static org.junit.jupiter.api.Assertions.*;
import com.mongodb.client.*;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Clock;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import mailuo.workbench.business.contracts.adapter.out.mongo.MongoContractRegister;
import mailuo.workbench.business.contracts.api.ContractFile.Material;
import mailuo.workbench.business.contracts.api.ContractLifecycle.*;
import mailuo.workbench.business.contracts.api.ContractPermissions;
import mailuo.workbench.business.contracts.api.ContractRecord;
import mailuo.workbench.business.contracts.application.*;
import mailuo.workbench.business.crm.api.CrmPositionAccess;
import mailuo.workbench.business.crm.api.CustomerCard;
import mailuo.workbench.business.crm.api.CustomerDirectory;
import mailuo.workbench.business.crm.adapter.out.mongo.MongoCustomers;
import mailuo.workbench.business.crm.application.CrmCustomers;
import static mailuo.workbench.business.contracts.application.CustomerSignedContracts.Relation.*;
import static mailuo.workbench.business.crm.api.CustomerCard.Type.*;
import mailuo.workbench.platform.identity.api.*;
import org.bson.Document;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named="MAILUO_DIRECTORY_TEST_MONGO",matches=".+")
class LatestSignedContractsMongoTests {
  private final Actor employee = new Actor("employee"), sales = new Actor("sales"), finance = new Actor("finance");
  private boolean financeGranted = true;
  private MongoClient client;
  private MongoDatabase db;
  private MongoContractRegister register;
  private LatestSignedContracts latest;

  @BeforeEach void setup() {
    client = MongoClients.create(System.getenv("MAILUO_DIRECTORY_TEST_MONGO"));
    db = client.getDatabase("mailuo_qa_latest_signed_" + UUID.randomUUID().toString().replace("-",""));
    register = new MongoContractRegister(db);
    var positions = new CrmPositionAccess() {
      public Set<String> readableOrganizations(Actor a) { return Set.of("business"); }
      public boolean canRead(Actor a,String org) { return canMaintain(a,org); }
      public boolean canMaintain(Actor a,String org) { return sales.equals(a) && org.equals("business"); }
      public void requireMaintain(Actor a,String org) { throw new AssertionError("write"); }
    };
    var permissions = new ResourceAccess() {
      public boolean permits(Actor a,String action,String org,String person) {
        return "business".equals(org) && (finance.equals(a) && action.equals(ContractPermissions.FINANCE)
            || sales.equals(a) && Set.of(ContractPermissions.MANAGE,ContractPermissions.ORIGINAL).contains(action));
      }
      public void require(Actor a,String action,String org,String person) { throw new AssertionError("write"); }
    };
    var management = new ContractManagement(register,null,positions,permissions,
        (a,labels) -> sales.equals(a) || finance.equals(a) && financeGranted && labels.equals(Set.of(ContentLabel.FINANCE)),
        null,null);
    latest = new LatestSignedContracts(register,management,a -> Set.of(employee,finance,sales).contains(a));
  }
  @AfterEach void close() { try { db.drop(); } finally { client.close(); } }

  private Material material(String amount,String date) {
    return new Material(1,amount,"CNY","保密价款出处","保密技术","保密技术出处","原件",null,date);
  }
  private void add(String id,String registered,String materialDate,boolean restricted,String org) {
    var lifecycle = new Snapshot(1,Status.IN_PROGRESS,registered,restricted,null,List.of());
    register.registerIntake(new ContractRecord(id,"HT-"+id,"正式登记 "+id,"customer",1),org,material("800",materialDate),lifecycle);
  }

  @Test void emptyUndatedAndPrivateDraftsDoNotBecomeLatest() {
    db.getCollection("contract_intake_drafts").insertOne(new Document("_id","private").append("signedOn","2099-12-31"));
    assertEquals(new LatestSignedContracts.Result(List.of(),0,0),latest.read(employee,true));
    add("missing",null,null,false,"business");
    add("legacy","2099-12-30","2099-12-29",true,"business");
    add("deleted","2099-12-31",null,false,"business");
    register.delete(register.state("deleted").orElseThrow(),"sales",Instant.now());
    assertEquals(new LatestSignedContracts.Result(List.of(),0,2),latest.read(employee,true));
    assertThrows(AccessDenied.class,() -> latest.read(new Actor("offboarded"),true));
    var allowed = latest.read(sales,false).rows().getFirst();
    assertEquals("legacy",allowed.id());
    assertEquals("2099-12-29",allowed.signedOn());
    assertFalse(allowed.priceVisible());
  }

  @Test void tiesAreStableAndOnlyVisibleDatesDetermineLatest() {
    for (int i=7;i>0;i--) add("contract-"+i,"2026-11-23",null,false,"another-department");
    add("older","2026-01-01",null,false,"business");
    add("hidden","2026-12-01","2026-12-01",true,"business");
    var result = latest.read(employee,true);
    assertEquals(7,result.tieCount());
    assertEquals(1,result.undated());
    assertEquals(List.of("contract-1","contract-2","contract-3","contract-4","contract-5"),
        result.rows().stream().map(LatestSignedContracts.Row::id).toList());
    assertTrue(result.rows().stream().allMatch(row -> !row.priceVisible() && row.amount() == null && row.currency() == null));
  }

  @Test void ranksVisibleDatesWithinTheInclusiveRangeAndSupportsEitherOpenEnd() {
    var first = LocalDate.of(2025,1,1);
    var last = LocalDate.of(2025,12,31);
    add("prior","2024-12-31",null,false,"business");
    add("first",first.toString(),null,false,"business");
    add("end-a",last.toString(),null,false,"business");
    add("end-b",last.toString(),null,false,"business");
    add("later","2026-01-01",null,false,"business");
    add("private-date","2026-10-01",last.toString(),true,"business");
    var employeeYear = latest.read(employee,false,first,last);
    assertEquals(List.of("end-a","end-b"),employeeYear.rows().stream().map(LatestSignedContracts.Row::id).toList());
    assertEquals(2,employeeYear.tieCount());
    assertEquals(1,employeeYear.undated());
    assertEquals(3,latest.read(sales,false,first,last).tieCount());
    assertEquals("first",latest.read(employee,false,first,first).rows().getFirst().id());
    assertEquals("first",latest.read(employee,false,null,first).rows().getFirst().id());
    assertEquals("later",latest.read(employee,false,last,null).rows().getFirst().id());
    assertThrows(IllegalArgumentException.class,() -> latest.read(employee,false,last,first));
  }

  @Test void noMatchesSeparatesKnownOutOfRangeDatesFromUnverifiableRegistrations() {
    var first = LocalDate.of(2025,1,1);
    var last = LocalDate.of(2025,12,31);
    add("outside","2026-02-01",null,false,"business");
    assertEquals(new LatestSignedContracts.Result(List.of(),0,0),latest.read(employee,true,first,last));
    add("undated",null,null,false,"business");
    add("hidden",null,"2025-08-01",true,"business");
    assertEquals(new LatestSignedContracts.Result(List.of(),0,2),latest.read(employee,true,first,last));
    var authorized = latest.read(sales,true,first,last);
    assertEquals("hidden",authorized.rows().getFirst().id());
    assertEquals(1,authorized.undated());
  }

  @Test void draftAndPublishedPricesRemainSeparateAndAnIncompleteApprovalIsNeverRecoveredByReading() {
    add("contract","2026-11-20","2026-11-19",false,"business");
    var state = register.state("contract").orElseThrow();
    register.save(state,"business",material("999","2026-11-19"),material("120","2026-11-17"));
    var publishedPrice = latest.read(finance,true).rows().getFirst();
    assertEquals("120",publishedPrice.amount());
    assertFalse(publishedPrice.draftPrice());
    var draftPrice = latest.read(sales,true).rows().getFirst();
    assertEquals("999",draftPrice.amount());
    assertTrue(draftPrice.draftPrice());
    financeGranted = false;
    assertFalse(latest.read(finance,true).rows().getFirst().priceVisible());
    register.save(register.state("contract").orElseThrow(),"business",material(null,"2026-11-19"),null);
    var missing = latest.read(sales,true).rows().getFirst();
    assertTrue(missing.priceVisible());
    assertNull(missing.amount());
    register.freeze(register.state("contract").orElseThrow(),"sales");
    var pending = latest.read(sales,true).rows().getFirst();
    assertEquals("2026-11-20",pending.signedOn());
    assertFalse(pending.priceVisible());
    assertNull(register.state("contract").orElseThrow().approvalId());
    assertEquals(0,db.getCollection("contract_review_materials").countDocuments());
  }

  private MongoCustomers profiles;
  private CustomerSignedContracts selections;
  private Set<String> allowed = Set.of("business");
  private CustomerCard person;

  private void loadCustomerFixtures() {
    profiles = new MongoCustomers(db);
    var access = new CrmPositionAccess() {
      public Set<String> readableOrganizations(Actor actor) { return allowed; }
      public boolean canRead(Actor actor, String org) { return allowed.contains(org); }
      public boolean canMaintain(Actor actor, String org) { return false; }
      public void requireMaintain(Actor actor, String org) { throw new AssertionError("write"); }
    };
    var crm = new CrmCustomers(profiles,null,category -> true,access,id -> false,Clock.systemUTC());
    selections = new CustomerSignedContracts(crm,latest,a -> Set.of(employee,finance,sales).contains(a));
    create("unit-a","测试研究所",COMPANY,null,"business","测试甲",List.of("试研 A"));
    create("unit-b","第二单位",COMPANY,null,"business",null,List.of("第二研究所"));
    create("outside","不可见企业",COMPANY,null,"outside","测试甲",List.of("试研 A"));
    person = create("natural","测试甲",PERSON,"unit-a","business",null,List.of());
  }

  private CustomerCard create(String id,String name, CustomerCard.Type type,String company,String dept,String contact,List<String> aliases) {
    return profiles.insert(new CustomerCard(id,name,dept,null,contact,null,null,null,true,0,type,company,aliases));
  }
  private void registerFor(String id,String customer,String signed) {
    register.registerIntake(new ContractRecord(id,"HT-"+id,"合同"+id,customer,1),"business",material("150",null),
        new Snapshot(1,Status.IN_PROGRESS,signed,false,null,List.of()));
  }
  private CustomerSignedContracts.ScopeResult query(String subject, CustomerSignedContracts.Relation relation) {
    return selections.read(employee,subject,relation,true,LocalDate.of(2025,1,1),LocalDate.of(2025,12,31));
  }

  @Test void identityMatchesOnlyRegisteredNamesNumbersAndAliasesAndKeepsAmbiguityWithinScope() {
    loadCustomerFixtures();
    assertEquals(person.customerNumber(),selections.identity(employee,"natural").number());
    assertThrows(CustomerDirectory.Missing.class,() -> selections.identity(employee,"outside"));
    assertEquals("unit-a",selections.matches(employee,"试研a").getFirst().id());
    assertEquals("natural",selections.matches(employee,person.customerNumber()).getFirst().id());
    assertTrue(selections.matches(employee,"试研").isEmpty());
    create("alias-collision","其他单位",COMPANY,null,"business",null,List.of("试研 A","测试甲"));
    assertEquals(Set.of("unit-a","alias-collision"),selections.matches(employee,"试研 A").stream()
        .map(CustomerSignedContracts.Customer::id).collect(java.util.stream.Collectors.toSet()));
    assertEquals(2,selections.matches(employee,"测试甲").size());
    assertThrows(CustomerDirectory.Missing.class,() -> query("outside",DIRECT));
    assertThrows(AccessDenied.class,() -> selections.matches(new Actor("offboarded"),"试研a"));
  }

  @Test void automaticallyUsesAffiliationOnlyWhenNoDirectRegistrationExistsInAnyPeriod() {
    loadCustomerFixtures();
    registerFor("a-contract","unit-a","2025-05-11");
    registerFor("wrong-newest","unit-b","2025-12-30");
    assertEquals(0,query("natural",DIRECT).registeredCount());
    var related = query("natural",REGISTERED_OR_AFFILIATED);
    assertEquals(AFFILIATED_COMPANY,related.relation());
    assertEquals("natural",related.subject().id());
    assertEquals("unit-a",related.target().id());
    assertEquals("a-contract",related.result().rows().getFirst().id());
    assertFalse(related.result().rows().getFirst().priceVisible());
    var priced = selections.read(sales,"natural",AFFILIATED_COMPANY,true,null,null);
    assertEquals("150",priced.result().rows().getFirst().amount());
    assertEquals("unit-a",query("natural",COMPANY_CONTACT).target().id());
    registerFor("past","natural","2024-01-01");
    var outside = query("natural",REGISTERED_OR_AFFILIATED);
    assertEquals(DIRECT,outside.relation());
    assertEquals(1,outside.registeredCount());
    assertTrue(outside.result().rows().isEmpty());
    registerFor("unknown","natural",null);
    assertEquals(1,query("natural",REGISTERED_OR_AFFILIATED).result().undated());
    registerFor("personal","natural","2025-04-09");
    assertEquals("personal",query("natural",REGISTERED_OR_AFFILIATED).result().rows().getFirst().id());
    assertEquals("a-contract",query("unit-a",DIRECT).result().rows().getFirst().id());
  }

  @Test void revalidatesCurrentAffiliationContactIdentityAndPermissionBeforeFollowUps() {
    loadCustomerFixtures();
    create("same-name","测试甲",PERSON,"unit-a","outside",null,List.of());
    assertNull(query("natural",COMPANY_CONTACT).target());
    assertThrows(AccessDenied.class,() -> selections.readBound(employee,"natural",COMPANY_CONTACT,"unit-a",true,null,null));
    assertNull(query("unit-a",AFFILIATED_COMPANY).target());
    profiles.update(new CustomerCard(person.id(),person.name(),"business",null,null,null,null,null,true,
        person.version(),PERSON,"unit-b",List.of()));
    assertThrows(AccessDenied.class,() -> selections.readBound(employee,"natural",AFFILIATED_COMPANY,"unit-a",true,null,null));
    assertEquals("unit-b",query("natural",AFFILIATED_COMPANY).target().id());
    assertNull(query("natural",COMPANY_CONTACT).target());
    assertThrows(AccessDenied.class,() -> selections.readBound(employee,"unit-a",DIRECT,"unit-b",true,null,null));
    var unattached = create("no-affiliation","另一人",PERSON,null,"business",null,List.of());
    assertEquals(unattached.id(),query(unattached.id(),REGISTERED_OR_AFFILIATED).target().id());
    create("outside-link","另名",PERSON,"outside","business",null,List.of());
    assertNull(query("outside-link",AFFILIATED_COMPANY).target());
    assertThrows(AccessDenied.class,() -> selections.readBound(employee,"outside-link",AFFILIATED_COMPANY,"outside",true,null,null));
    allowed = Set.of();
    assertTrue(selections.matches(employee,"测试研究所").isEmpty());
    assertThrows(CustomerDirectory.Missing.class,() -> selections.readBound(employee,"unit-b",DIRECT,"unit-b",true,null,null));
  }
}
