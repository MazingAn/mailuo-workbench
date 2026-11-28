package mailuo.workbench.business.projects;

import static org.junit.jupiter.api.Assertions.*;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import java.lang.reflect.Proxy;
import java.time.Clock;
import java.util.*;
import mailuo.workbench.business.crm.api.*;
import mailuo.workbench.business.projects.adapter.out.mongo.MongoProjects;
import mailuo.workbench.business.projects.api.ContractProjectAction.*;
import mailuo.workbench.business.projects.api.ProjectFile.*;
import mailuo.workbench.business.projects.api.ProjectReferences;
import mailuo.workbench.business.projects.application.*;
import mailuo.workbench.business.projects.port.out.ProjectContracts;
import mailuo.workbench.platform.directory.api.DirectoryRoster;
import mailuo.workbench.platform.identity.api.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import tools.jackson.databind.json.JsonMapper;

@EnabledIfEnvironmentVariable(named="MAILUO_DIRECTORY_TEST_MONGO", matches=".+")
class ContractProjectActionsMongoTests {
  private final Actor actor = new Actor("owner");
  private final String contract = "fixture-contract", chat = id(), turn = id();
  private final Set<String> readable = new HashSet<>(Set.of("department", "read-only"));
  private boolean contractVisible = true, customerVisible = true;
  private long revision = 0;
  private final Clock clock = Clock.systemUTC();
  private final Template template = new Template("general", 1, "通用项目", null,
      List.of(new Field("contractNumber", "合同编号", "商务", Kind.TEXT, false, null, List.of())),
      List.of("启动"), List.of(new Section("basic", "概况", null)));
  private final DirectoryRoster directory = (DirectoryRoster) Proxy.newProxyInstance(DirectoryRoster.class.getClassLoader(),
      new Class<?>[]{DirectoryRoster.class}, (proxy, method, args) -> switch (method.getName()) {
        case "allOrganizations" -> List.of(org("department"), org("read-only"), org("private"));
        case "findOrganization" -> Optional.of(org((String)args[0]));
        case "findPerson" -> Optional.of(new DirectoryRoster.Person("owner", "经办人"));
        case "organizationNames" -> Map.of("department", "本部门", "read-only", "可读部门");
        case "personNames" -> Map.of("owner", "经办人");
        case "unavailableForWork" -> false;
        default -> throw new AssertionError(method);
      });
  private final ResourceAccess access = new ResourceAccess() {
    public boolean permits(Actor who, String permission, String org, String person) {
      return readable.contains(org) && (permission.equals("projects.read") || org.equals("department"));
    }
    public void require(Actor who, String permission, String org, String person) {
      if (!permits(who, permission, org, person)) throw new AccessDenied();
    }
  };
  private final ProjectContracts contracts = new ProjectContracts() {
    public boolean readableForConversation(Actor who, String id) { return contractVisible && contract.equals(id); }
    public Contract requireReadable(Actor who, String id) {
      if (!readableForConversation(who, id)) throw new ProjectReferences.Missing();
      return new Contract(id, "CX-01", "测试研究任务合同", "customer", revision);
    }
    public List<Contract> page(Actor who, int offset, int limit) { throw new AssertionError(); }
    public ContractSummary readableSummary(Actor who, String id) { throw new AssertionError(); }
  };
  private final CustomerDirectory customers = (who, id) -> {
    if (!customerVisible || !id.equals("customer")) throw new CustomerDirectory.Missing();
    return new CustomerCard(id, "隔离客户", "department", null, null, null, null, null, true, 1);
  };
  private MongoClient client;
  private MongoDatabase db;
  private MongoProjects store;
  private Projects projects;
  private ContractProjectActions actions;
  private static String id() { return UUID.randomUUID().toString(); }
  private static DirectoryRoster.Organization org(String id) { return new DirectoryRoster.Organization(id, id, null); }

  @BeforeEach void open() {
    client = MongoClients.create(System.getenv("MAILUO_DIRECTORY_TEST_MONGO"));
    db = client.getDatabase("mailuo_qa_project_action_" + id().replace("-", ""));
    reopen();
  }
  private void reopen() {
    store = new MongoProjects(db, JsonMapper.builder().build());
    var templates = new ProjectTemplates(List.of(template));
    projects = new Projects(store, templates, access, directory, customers, contracts, clock);
    actions = new ContractProjectActions(projects, store, contracts, directory, customers, templates);
  }
  @AfterEach void close() {
    if (db != null) db.drop();
    if (client != null) client.close();
  }
  private String insert(String org, String customer, String number, String name, List<ContractLink> links) {
    var id = id();
    var input = new Input(0, name, org, "owner", customer, "general", 1, Status.DRAFT,
        number == null ? Map.of() : Map.of("contractNumber", number), Map.of(), List.of());
    assertTrue(store.insert(new Project(id, 1, input, template, links, "owner", clock.instant(), clock.instant())));
    return id;
  }
  private Choice create(String name, String org) { return new Choice(Mode.CREATE, revision, null, null, name, org, true); }
  private Choice select(String project, long version) { return new Choice(Mode.LINK, revision, project, version, null, null, true); }

  @Test void newProjectAndFirstLinkShareOneWriteAndReplaySurvivesRestartAndNormalChanges() {
    var options = actions.options(actor, contract, chat, turn);
    assertTrue(options.candidates().isEmpty());
    assertEquals(List.of("department"), options.organizations().stream().map(Organization::id).toList());
    assertEquals("隔离客户", options.customerName());
    assertEquals("经办人", options.ownerName());
    var choice = create("新项目", "department");
    var receipt = actions.confirm(actor, contract, chat, turn, choice);
    assertEquals(1, db.getCollection("projects").countDocuments());
    var project = store.find(receipt.projectId()).orElseThrow();
    assertEquals(1, project.version());
    assertEquals(Status.DRAFT, project.information().status());
    assertEquals("customer", project.information().customerId());
    assertEquals("CX-01", project.information().values().get("contractNumber"));
    assertEquals(1, project.contracts().size());
    assertEquals(contract, project.contracts().getFirst().contractId());
    assertEquals("owner", project.contracts().getFirst().confirmedBy());
    // Simulate the same ordinary document update as a later project edit.
    assertTrue(store.replace(new Project(project.id(), 2, project.information(), template, project.contracts(),
        project.createdBy(), project.createdAt(), clock.instant()), 1));
    reopen();
    assertEquals(receipt, actions.confirm(actor, contract, chat, turn, choice));
    assertEquals(receipt, actions.options(actor, contract, chat, turn).receipt());
    assertEquals(Optional.of(project.id()), actions.confirmedProject(actor, contract, chat, turn));
    assertTrue(actions.confirmedProject(new Actor("other"), contract, chat, turn).isEmpty());
    assertTrue(actions.confirmedProject(actor, contract, id(), turn).isEmpty());
    assertThrows(IllegalStateException.class, () -> actions.confirm(actor, contract, chat, turn, create("另一名称", "department")));
    assertThrows(IllegalStateException.class, () -> actions.confirm(actor, contract, id(), id(), choice));
    assertEquals(1, db.getCollection("projects").countDocuments());
    readable.clear();
    assertTrue(actions.confirmedProject(actor, contract, chat, turn).isEmpty());
    readable.add("department");
    contractVisible = false;
    assertTrue(actions.confirmedProject(actor, contract, chat, turn).isEmpty());
    assertThrows(ProjectReferences.Missing.class, () -> actions.confirm(actor, contract, chat, turn, choice));
    contractVisible = true;
    projects.unlinkContract(actor, project.id(), contract, 2);
    assertTrue(actions.confirmedProject(actor, contract, chat, turn).isEmpty());
    assertThrows(IllegalStateException.class, () -> actions.confirm(actor, contract, chat, turn, choice));
    assertTrue(store.find(project.id()).orElseThrow().contracts().isEmpty());
  }

  @Test void candidatesAreAuthorizedEvidenceAndStaleUnrelatedOrReadOnlyTargetsCannotBeConfirmed() {
    var byCustomer = insert("department", "customer", null, "同名项目", List.of());
    var byNumber = insert("department", null, "cx-01", "同名项目", List.of());
    var readOnly = insert("read-only", "customer", null, "只读候选", List.of());
    var unrelated = insert("department", "other", "CX-01", "其他客户", List.of());
    var hidden = insert("private", "customer", "CX-01", "不可见", List.of());
    var options = actions.options(actor, contract, chat, turn);
    assertEquals(3, options.candidates().size());
    assertEquals(byNumber, options.candidates().getFirst().projectId());
    assertTrue(options.candidates().getFirst().reasons().contains("录入的合同编号一致"));
    assertFalse(options.candidates().stream().filter(c -> c.projectId().equals(readOnly)).findFirst().orElseThrow().canManage());
    assertTrue(options.organizations().isEmpty());
    assertThrows(IllegalStateException.class, () -> actions.confirm(actor, contract, chat, turn, create("绕过候选", "department")));
    assertThrows(AccessDenied.class, () -> actions.confirm(actor, contract, chat, turn, select(readOnly, 1)));
    assertThrows(ProjectReferences.Missing.class, () -> actions.confirm(actor, contract, chat, turn, select(hidden, 1)));
    assertThrows(IllegalArgumentException.class, () -> actions.confirm(actor, contract, chat, turn, select(unrelated, 1)));
    assertThrows(IllegalStateException.class, () -> actions.confirm(actor, contract, chat, turn, select(byCustomer, 9)));
    var stale = select(byNumber, 1);
    revision = 1;
    assertThrows(IllegalStateException.class, () -> actions.confirm(actor, contract, chat, turn, stale));
    var receipt = actions.confirm(actor, contract, chat, turn, select(byCustomer, 1));
    assertEquals(byCustomer, receipt.projectId());
    assertThrows(IllegalStateException.class, () -> actions.confirm(actor, contract, chat, turn, select(byNumber, 1)));
    assertTrue(store.find(byNumber).orElseThrow().contracts().isEmpty());
    var link = store.find(byCustomer).orElseThrow().contracts().getFirst();
    var next = id();
    assertTrue(actions.options(actor, contract, chat, next).candidates().getFirst().alreadyLinked());
    actions.confirm(actor, contract, chat, next, select(byCustomer, 2));
    assertEquals(List.of(link), store.find(byCustomer).orElseThrow().contracts());
    assertEquals(Optional.of(byCustomer), actions.confirmedProject(actor, contract, chat, turn));
  }

  @Test void deniedCreationLeavesNoProjectOrReceipt() {
    assertThrows(AccessDenied.class, () -> actions.confirm(actor, contract, chat, turn, create("项目", "read-only")));
    customerVisible = false;
    assertTrue(actions.options(actor, contract, chat, turn).organizations().isEmpty());
    assertThrows(CustomerDirectory.Missing.class, () -> actions.confirm(actor, contract, chat, turn, create("项目", "department")));
    assertEquals(0, db.getCollection("projects").countDocuments());
    assertTrue(actions.confirmedProject(actor, contract, chat, turn).isEmpty());
    assertThrows(IllegalArgumentException.class, () -> new Choice(Mode.LINK, 0L, "project", 1L, null, null, false));
  }

  @Test void concurrentConfirmationOfOneCardCreatesOneProjectAndReturnsTheSameReceipt() throws Exception {
    var choice = create("并发确认", "department");
    try (var pool = java.util.concurrent.Executors.newFixedThreadPool(4)) {
      var start = new java.util.concurrent.CyclicBarrier(4);
      var results = new ArrayList<java.util.concurrent.Future<Receipt>>();
      for (int i = 0; i < 4; i++) results.add(pool.submit(() -> {
        start.await(5, java.util.concurrent.TimeUnit.SECONDS);
        return actions.confirm(actor, contract, chat, turn, choice);
      }));
      var receipts = new HashSet<Receipt>();
      for (var result : results) receipts.add(result.get(10, java.util.concurrent.TimeUnit.SECONDS));
      assertEquals(1, receipts.size());
      assertEquals(1, db.getCollection("projects").countDocuments());
    }
  }
}
