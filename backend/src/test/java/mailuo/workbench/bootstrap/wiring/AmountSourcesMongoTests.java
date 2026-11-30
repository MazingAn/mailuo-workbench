package mailuo.workbench.bootstrap.wiring;

import static org.junit.jupiter.api.Assertions.*;
import com.mongodb.client.*;
import java.lang.reflect.Proxy;
import java.time.*;
import java.util.*;
import mailuo.workbench.ai.conversation.api.ResourceContext.Ref;
import mailuo.workbench.ai.conversation.application.ResourceContexts;
import mailuo.workbench.ai.conversation.application.FinalizeTurn;
import mailuo.workbench.ai.conversation.application.PrepareTurn;
import mailuo.workbench.ai.conversation.application.TurnPlanner;
import mailuo.workbench.ai.conversation.application.TurnIntent;
import mailuo.workbench.business.contracts.adapter.out.mongo.MongoContractRegister;
import mailuo.workbench.business.contracts.api.ContractFile.Material;
import mailuo.workbench.business.contracts.api.ContractLifecycle.Snapshot;
import mailuo.workbench.business.contracts.api.ContractPermissions;
import mailuo.workbench.business.contracts.api.ContractRecord;
import mailuo.workbench.business.contracts.application.*;
import mailuo.workbench.business.crm.api.*;
import mailuo.workbench.business.projects.adapter.out.mongo.*;
import mailuo.workbench.business.projects.api.ProjectExecution.*;
import mailuo.workbench.business.projects.api.ProjectFile.*;
import mailuo.workbench.business.projects.application.*;
import mailuo.workbench.platform.directory.api.DirectoryRoster;
import mailuo.workbench.platform.identity.api.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import tools.jackson.databind.json.JsonMapper;

@EnabledIfEnvironmentVariable(named="MAILUO_DIRECTORY_TEST_MONGO",matches=".+")
class AmountSourcesMongoTests {
  private final Actor reader = new Actor("reader");
  private final Set<String> rights = new HashSet<>(Set.of("projects.read",ContractPermissions.MANAGE,ContractPermissions.ORIGINAL));
  private boolean showCustomer = true;
  private final Ref maximum = new Ref("CONTRACT_AMOUNT_RANK","maximum"), latest = new Ref("PROJECT_ACTIVITY_AMOUNT","latest");
  private MongoClient client;
  private MongoDatabase db;
  private MongoContractRegister register;
  private MongoProjects projects;
  private MongoProjectExecution execution;
  private Projects projectService;
  private ResourceAccess access;
  private final DirectoryRoster directory = (DirectoryRoster) Proxy.newProxyInstance(DirectoryRoster.class.getClassLoader(),
      new Class<?>[] {DirectoryRoster.class}, (proxy, method, args) -> switch (method.getName()) {
        case "findPerson" -> Optional.of(new DirectoryRoster.Person((String)args[0], "经办人"));
        case "unavailableForWork" -> false;
        case "workingPeopleIn" -> List.of(new DirectoryRoster.Person("owner","原负责人"),new DirectoryRoster.Person("other","接手人"));
        default -> throw new AssertionError(method);
      });
  private ResourceContexts resources;

  @BeforeEach void setup() {
    client = MongoClients.create(System.getenv("MAILUO_DIRECTORY_TEST_MONGO"));
    db = client.getDatabase("mailuo_qa_amount_sources_" + UUID.randomUUID().toString().replace("-",""));
    var json = JsonMapper.builder().build();
    register = new MongoContractRegister(db);
    projects = new MongoProjects(db,json);
    execution = new MongoProjectExecution(db,json);
    access = new ResourceAccess() {
      public boolean permits(Actor actor,String action,String org,String owner) { return rights.contains(action) && "dept".equals(org); }
      public void require(Actor actor,String action,String org,String owner) { if (!permits(actor,action,org,owner)) throw new AccessDenied(); }
    };
    var positions = new CrmPositionAccess() {
      public Set<String> readableOrganizations(Actor actor) { return Set.of("dept"); }
      public boolean canRead(Actor actor,String org) { return org.equals("dept"); }
      public boolean canMaintain(Actor actor,String org) { return org.equals("dept"); }
      public void requireMaintain(Actor actor,String org) { throw new AssertionError("write"); }
    };
    CustomerDirectory customers = (actor,id) -> {
      if (!showCustomer) throw new CustomerDirectory.Missing();
      return new CustomerCard(id,"登记客户"+id,"dept",null,null,null,null,null,true,1,CustomerCard.Type.COMPANY,null);
    };
    var contracts = new ContractManagement(register,customers,positions,access,(actor,labels)->true,null,null);
    var amounts = new ContractAmountRegister(register,contracts,reader::equals);
    projectService = new Projects(projects,null,access,directory,customers,new ProjectConfiguration().projectContracts(contracts),Clock.systemUTC());
    var progress = new ExecuteProjects(projectService,execution,access,directory,Clock.systemUTC());
    var projectSource = new LatestProjectAmountSource(progress,
        amounts,reader::equals,"Asia/Shanghai");
    var contractSource = new ResourceContextConfiguration().contractResourceProvider(contracts, projectService, progress, json, null);
    resources = new ResourceContexts(List.of(projectSource,new MaximumContractAmountSource(amounts,customers),contractSource),Clock.systemUTC());
  }
  @AfterEach void close() { try { db.drop(); } finally { client.close(); } }

  private Material material(long version,String amount,String currency) {
    return new Material(version,amount,currency,"价款条款",null,null,null,null,null);
  }
  private void contract(String id,String title,String amount,String currency,String org) {
    register.registerIntake(new ContractRecord(id,"HT-"+id,title,id,1),org,material(1,amount,currency),Snapshot.unrecorded(null));
  }
  private void project(String id,String org,List<ContractLink> links) {
    var template = new Template("general",1,"通用",null,List.of(),List.of("执行"),List.of());
    var input = new Input(1,"项目"+id,org,"owner",null,"general",1,Status.ACTIVE,Map.of(),Map.of(),List.of());
    var newerFileDate = Instant.parse("2030-10-10T00:00:00Z");
    assertTrue(projects.insert(new Project(id,1,input,template,links,"owner",newerFileDate,newerFileDate)));
  }
  private void plan(String id,StepState state,boolean historical,long time) {
    var step = new Step("s","执行阶段",null,state,"owner",null,null,null,null);
    assertTrue(execution.save(new Plan(id,1,historical,List.of(step),"owner",Instant.ofEpochSecond(time)),0));
  }
  private String body(Ref ref) { return resources.primary(reader,ref).text(); }
  private Ref evidence(Ref ref) { return ResourceContexts.primaryEvidence(resources.primary(reader,ref)); }

  private Material dated(long revision, String amount, String currency, String date) {
    return new Material(revision, amount, currency, "价款条款", null, null, null, null, date);
  }

  private void datedContract(String id, String title, String amount, String currency, String date, String org) {
    register.registerIntake(new ContractRecord(id, "HT-" + id, title, "c", 1), org, dated(1, amount, currency, date),
        Snapshot.unrecorded(date));
  }

  private Ref signedPeriod(String period) { return new Ref(maximum.kind(), "maximum/" + period); }

  @Test void confirmedProjectsOnAnExactContractReopenOnlyWhileTheFieldAndBothPermissionsStillHold() {
    datedContract("alpha", "北港测绘", "1200", "CNY", "2023-02-01", "dept");
    datedContract("beta", "南桥修缮", "2000", "CNY", "2026-01-01", "dept");
    var alpha = new Ref("CONTRACT", "alpha");
    var beta = new Ref("CONTRACT", "beta");
    var confirmed = new ContractLink("alpha", 1, "", null, "owner", Instant.EPOCH);
    project("草案", "dept", List.of(new ContractLink("alpha", 1, "", null, null, null)));
    project("无权", "elsewhere", List.of(confirmed));
    project("南桥", "dept", List.of(new ContractLink("beta", 1, "", null, "owner", Instant.EPOCH)));
    var planner = new TurnPlanner(new PrepareTurn(null), (actor,question,context) ->
        new TurnIntent.Decision("contract.linked_projects",""), null, resources, new FinalizeTurn(null,null,null,resources));
    var previous = List.of(alpha, evidence(alpha));
    var empty = planner.planScoped(reader, "对应项目进度怎么样", List.of(), "CONTRACT_FOLLOW_UP", previous);
    assertEquals("contract.linked_projects", empty.capability());
    assertTrue(empty.reply().contains("北港测绘") && empty.reply().contains("尚无已确认关联"), empty.reply());
    assertEquals(alpha, empty.references().getFirst());
    var receipt = empty.references().getLast();
    assertTrue(receipt.id().startsWith("f/links/CONTRACT/alpha#"));
    assertEquals(empty.reply(),resources.resolve(reader,List.of(receipt)).resources().getFirst().text());

    project("北港一期", "dept", List.of(confirmed));
    plan("北港一期", StepState.IN_PROGRESS, false, 9000);
    assertEquals(List.of(receipt),resources.resolve(reader,List.of(receipt)).unavailable());
    var actual = planner.planScoped(reader,"对应项目进度怎么样",List.of(),"CONTRACT_FOLLOW_UP",previous);
    assertTrue(actual.reply().contains("项目北港一期") && actual.reply().contains("执行计划进行中"), actual.reply());
    for (var excluded : List.of("项目草案","项目无权","项目南桥","南桥修缮")) assertFalse(actual.reply().contains(excluded), actual.reply());
    var different = planner.planScoped(reader,"对应项目进度怎么样",List.of(beta),"CONTRACT_FOLLOW_UP",previous);
    assertTrue(different.reply().contains("南桥修缮") && different.reply().contains("项目南桥"),different.reply());
    var progressReceipt = actual.references().getLast();
    var finished = new Step("s", "执行阶段", null, StepState.DONE, "owner", null, null, null, null);
    assertTrue(execution.save(new Plan("北港一期", 2, false, List.of(finished), "owner", Instant.ofEpochSecond(9050)), 1));
    assertEquals(List.of(progressReceipt),resources.resolve(reader,List.of(progressReceipt)).unavailable());
    var revised = planner.planScoped(reader,"对应项目进度怎么样",List.of(),"CONTRACT_FOLLOW_UP",previous);
    assertTrue(revised.reply().contains("已完成") && revised.reply().contains("100%"), revised.reply());
    var saved = revised.references().getLast();
    rights.remove("projects.read");
    assertEquals(List.of(saved),resources.resolve(reader,List.of(saved)).unavailable());
    var hidden = planner.planScoped(reader,"对应项目进度怎么样",List.of(alpha),"CONTRACT_FOLLOW_UP",List.of());
    assertFalse(hidden.reply().contains("项目北港一期"));
    assertTrue(hidden.reply().contains("可见的项目中尚无已确认关联"));
    var lastReceipt = hidden.references().getLast();
    rights.clear();
    assertEquals(List.of(lastReceipt),resources.resolve(reader,List.of(lastReceipt)).unavailable());
    var denied = planner.planScoped(reader,"对应项目进度怎么样",List.of(alpha),"CONTRACT_FOLLOW_UP",List.of());
    assertTrue(denied.references().isEmpty());
    assertFalse(denied.reply().contains("北港"));
  }

  @Test void filtersByRegisteredSigningDateBeforeComparingVisiblePricesAndCurrencies() {
    datedContract("prior", "跨年高价", "99900", "CNY", "2023-12-31", "dept");
    datedContract("first", "月初并列", "700", "CNY", "2024-02-01", "dept");
    datedContract("last", "闰日并列", "700.00", "CNY", "2024-02-29", "dept");
    datedContract("dec", "年末高价", "1200", "CNY", "2024-12-31", "dept");
    datedContract("outside", "区间外美元", "900", "USD", "2025-01-01", "dept");
    datedContract("feb", "当月美元", "22", "USD", "2024-02-18", "dept");
    datedContract("invalid", "错日期高价", "97000", "CNY", "2024-02-31", "dept");
    datedContract("deleted", "删前高价", "99999", "CNY", "2024-02-15", "dept");
    register.delete(register.state("deleted").orElseThrow(), "owner", Instant.EPOCH);
    var month = signedPeriod("2024-02");
    var monthly = body(month);
    for (var value : List.of("2024年2月", "2 份合同并列", "月初并列", "闰日并列", "当月美元", "跨币种", "缺少可核对的签订日期"))
      assertTrue(monthly.contains(value), monthly);
    for (var value : List.of("年末高价", "跨年高价", "区间外美元", "错日期高价", "删前高价", "99,999"))
      assertFalse(monthly.contains(value), monthly);
    assertTrue(body(signedPeriod("2024")).contains("年末高价"));
    assertTrue(body(maximum).contains("跨年高价"));
    var empty = body(signedPeriod("2026"));
    for (var value : List.of("2026年", "没有符合条件", "缺少可核对的签订日期")) assertTrue(empty.contains(value), empty);
    assertFalse(empty.contains("公司合同台账暂无"));
    for (var id : List.of("2024-2", "2024-00", "2024-13", "2024-02-01", "")) {
      var ref = signedPeriod(id);
      assertEquals(List.of(ref), resources.resolve(reader, List.of(ref)).unavailable());
    }
    var cited = evidence(month);
    assertEquals(monthly, resources.resolve(reader, List.of(cited)).resources().getFirst().text());
  }

  @Test void signedPeriodUsesPublicRegistrationOrReadersMaterialAndDoesNotDiscloseHiddenCounts() {
    datedContract("version", "版本合同", "400", "CNY", "2025-01-01", "dept");
    register.save(register.state("version").orElseThrow(), "dept",
        dated(2, "900", "CNY", "2026-01-01"), dated(1, "400", "CNY", "2025-01-01"));
    var publicDate = new Snapshot(1, mailuo.workbench.business.contracts.api.ContractLifecycle.Status.PENDING,
        "2025-02-02", false, null, List.of());
    register.registerIntake(new ContractRecord("pub", "HT-pub", "公开签订日", "c", 1), "dept",
        dated(1, "50", "CNY", "2026-02-02"), publicDate);
    var v2026 = signedPeriod("2026");
    var editAnswer = body(v2026);
    assertTrue(editAnswer.contains("当前可见草稿 v2") && editAnswer.contains("900"), editAnswer);
    assertTrue(body(signedPeriod("2025")).contains("公开签订日"));
    var old = evidence(v2026);
    rights.clear();
    rights.add(ContractPermissions.FINANCE);
    assertTrue(resources.authorized(reader, List.of(old)).isEmpty());
    var published = body(signedPeriod("2025"));
    assertTrue(published.contains("版本合同") && published.contains("400") && published.contains("已发布材料 v1"), published);
    var restricted = body(v2026);
    assertTrue(restricted.contains("当前账号无法核对全部") && restricted.contains("没有符合条件"), restricted);
    datedContract("hiddenMatch", "不可见本期", "9000000", "CNY", "2026-03-01", "secret");
    datedContract("hiddenOther", "不可见外期", "8000000", "CNY", "2011-09-01", "secret");
    datedContract("hiddenDate", "不可见无日期", "7000000", "CNY", null, "secret");
    assertEquals(restricted, body(v2026));
    var granted = evidence(signedPeriod("2025"));
    assertTrue(resources.authorized(new Actor("former"), List.of(granted)).isEmpty());
  }

  @Test void ranksAllRegistrationsNumericallyAndSeparatesCustomersTiesCurrenciesAndIncompleteRows() {
    for (int i=0; i<106; i++) contract(String.format("a%03d",i),"普通登记","999","CNY","dept");
    contract("z1","较大合同","2000.00","CNY","dept");
    contract("z2","同额合同","2000","CNY","dept");
    contract("z3","美元合同","99","USD","dept");
    contract("z4","无金额",null,"CNY","dept");
    contract("z5","金额损坏","1E999999","CNY","dept");
    contract("z6","无权的合同名","999999","CNY","secret");
    var text = body(maximum);
    for (var match : List.of("2,000","2 份合同并列","较大合同","同额合同","登记客户z1","登记客户z2","美元合同",
        "跨币种","未发布草稿","有 2 份","无法确定公司全台账")) assertTrue(text.contains(match),text);
    assertFalse(text.contains("无权的合同名"));
    assertFalse(text.contains("999999"));
    assertFalse(text.contains("普通登记"));
    var ref = evidence(maximum);
    assertEquals(List.of(ref),resources.authorized(reader,List.of(ref)));
    showCustomer = false;
    assertTrue(resources.authorized(reader,List.of(ref)).isEmpty());
    assertFalse(body(maximum).contains("登记客户z1"));
    assertTrue(resources.authorized(new Actor("former"),List.of(ref)).isEmpty());
  }

  @Test void selectsOneCurrentRevisionForEachReaderAndRechecksAfterRevocation() {
    contract("a","修订合同","100","CNY","dept");
    register.save(register.state("a").orElseThrow(),"dept",material(2,"1000","CNY"),material(1,"100","CNY"));
    contract("b","第二合同","500","CNY","dept");
    register.save(register.state("b").orElseThrow(),"dept",material(2,"499","CNY"),material(1,"500","CNY"));
    assertTrue(body(maximum).contains("当前可见草稿 v2"));
    assertTrue(body(maximum).contains("修订合同"));
    var draftEvidence = evidence(maximum);
    rights.clear(); rights.add(ContractPermissions.FINANCE);
    var published = body(maximum);
    for (var match : List.of("全部 2 份","第二合同","500","已发布材料 v1","全台账已发布")) assertTrue(published.contains(match),published);
    assertTrue(resources.authorized(reader,List.of(draftEvidence)).isEmpty());
    var publishedEvidence = evidence(maximum);
    rights.clear();
    assertTrue(resources.authorized(reader,List.of(publishedEvidence)).isEmpty());
    assertFalse(body(maximum).contains("第二合同"));
    assertFalse(body(maximum).contains("500"));
  }

  @Test void projectOrderingIgnoresArchiveEditsPlansAndBackfillsAndJoinsOnlyConfirmedContracts() {
    assertTrue(body(latest).contains("暂无项目"));
    project("档案","dept",List.of());
    assertTrue(body(latest).contains("已有档案"));
    contract("A","人民币合同","100","CNY","dept");
    contract("B","美金合同","20","USD","dept");
    contract("C","已升级合同","321","CNY","dept");
    register.save(register.state("C").orElseThrow(),"dept",material(2,"999","CNY"),null);
    contract("D","未确认合同","1200","CNY","dept");
    contract("E","被撤权合同","700","CNY","secret");
    var confirmed = Instant.EPOCH;
    project("实绩","dept",List.of(new ContractLink("A",1,"主合同",null,"owner",confirmed),
        new ContractLink("B",1,"另案",null,"owner",confirmed), new ContractLink("C",1,"修订",null,"owner",confirmed),
        new ContractLink("D",1,"候选",null,null,null), new ContractLink("E",1,"隐藏",null,"owner",confirmed)));
    project("并列","dept",List.of());
    project("排期","dept",List.of());
    project("补录","dept",List.of());
    project("保密","secret",List.of());
    plan("实绩",StepState.IN_PROGRESS,false,30);
    plan("并列",StepState.BLOCKED,false,30);
    plan("排期",StepState.TODO,false,50);
    plan("补录",StepState.DONE,true,60);
    plan("保密",StepState.DONE,false,70);
    var text = body(latest);
    for (var match : List.of("2 个项目并列","项目实绩","项目并列","人民币合同","美金合同","版本已变","2 份合同","20 USD"))
      assertTrue(text.contains(match),text);
    for (var notVisible : List.of("项目档案","项目排期","项目补录","项目保密","未确认合同","被撤权合同","1,099"))
      assertFalse(text.contains(notVisible),text);
    var ref = evidence(latest);
    rights.remove("projects.read");
    assertTrue(resources.authorized(reader,List.of(ref)).isEmpty());
    assertTrue(body(latest).contains("暂无项目"));
  }

  private ExecuteProjects at(long second) {
    return new ExecuteProjects(projectService,execution,access,directory,Clock.fixed(Instant.ofEpochSecond(second),ZoneOffset.UTC));
  }

  @Test void reschedulingOrReassigningWorkDoesNotRefreshActivityButChangesToExecutionEvidenceDo() {
    rights.add("projects.manage");
    project("甲","dept",List.of());
    project("乙","dept",List.of());
    var done = new Step("phase-1","完成交付",null,StepState.DONE,"owner",null,"1970-01-01","交付凭据",null);
    var waiting = new Step("next","后续",null,StepState.TODO,"owner",null,null,null,null);
    var working = new Step("phase-1","正在交付",null,StepState.IN_PROGRESS,"owner",null,null,null,null);
    assertEquals(Instant.ofEpochSecond(10),at(10).change(reader,"甲",new Change(0,false,List.of(done,waiting))).plan().lastActivityAt());
    at(20).change(reader,"乙",new Change(0,false,List.of(working)));
    var newest = evidence(latest);
    var rescheduled = new Step("next","更名后的任务","引导",StepState.TODO,"other","1970-01-03",null,null,"安排下一周");
    var saved = at(30).change(reader,"甲",new Change(1,false,List.of(done,rescheduled))).plan();
    assertEquals(Instant.ofEpochSecond(30),saved.updatedAt());
    assertEquals(Instant.ofEpochSecond(10),saved.lastActivityAt());
    assertTrue(body(latest).contains("项目乙"));
    assertEquals(List.of(newest),resources.authorized(reader,List.of(newest)));
    var note = new AppendNote("actual",2L,"客户确认签收");
    var receipt = at(40).appendNote(reader,"甲","phase-1",note);
    assertEquals(receipt,at(45).appendNote(reader,"甲","phase-1",note));
    assertEquals(Instant.ofEpochSecond(40),execution.find("甲").orElseThrow().lastActivityAt());
    assertTrue(body(latest).contains("项目甲"));
    assertTrue(resources.authorized(reader,List.of(newest)).isEmpty());
  }

  @Test void oldPlansWithoutIndependentTimeOnlyUseFirstSaveWhenItProvesExecution() {
    project("旧","dept",List.of());
    var work = new Step("phase-1","已推进",null,StepState.IN_PROGRESS,"owner",null,null,null,null);
    assertTrue(execution.save(new Plan("旧",3,false,List.of(work),"owner",Instant.ofEpochSecond(1000)),0));
    // Historical JSON predates the lastActivityAt component.
    var collection = db.getCollection("project_execution");
    var row = collection.find(new org.bson.Document("_id","旧")).first();
    var data = org.bson.Document.parse(row.getString("data"));
    data.remove("lastActivityAt");
    collection.updateOne(new org.bson.Document("_id","旧"),new org.bson.Document("$set",new org.bson.Document("data",data.toJson())));
    assertTrue(body(latest).contains("旧记录没有可核实的实绩更新时间"));
    project("可核对","dept",List.of());
    plan("可核对",StepState.IN_PROGRESS,false,50);
    var answer = body(latest);
    assertTrue(answer.contains("首次保存时已有执行实绩"),answer);
    assertTrue(answer.contains("另有 1 个可见项目"),answer);
    assertFalse(answer.contains("「项目旧」"),answer);
  }
}
