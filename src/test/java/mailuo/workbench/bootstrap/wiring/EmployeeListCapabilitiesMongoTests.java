package mailuo.workbench.bootstrap.wiring;

import static org.junit.jupiter.api.Assertions.*;

import com.mongodb.client.*;
import java.lang.reflect.*;
import java.time.*;
import java.util.*;
import mailuo.workbench.ai.conversation.api.ResourceContext.Ref;
import mailuo.workbench.ai.conversation.application.*;
import mailuo.workbench.ai.conversation.application.BusinessCapabilities.*;
import mailuo.workbench.ai.conversation.port.out.ResourceProvider;
import mailuo.workbench.bootstrap.ops.StandingSops;
import mailuo.workbench.business.crm.api.CustomerGraph.EdgeType;
import mailuo.workbench.business.crm.application.MarketCustomers;
import mailuo.workbench.business.crm.port.out.CustomerRelationshipStore;
import mailuo.workbench.business.invoices.adapter.out.mongo.MongoInvoices;
import mailuo.workbench.business.invoices.api.InvoiceFile;
import mailuo.workbench.business.invoices.application.Invoices;
import mailuo.workbench.business.invoices.port.out.*;
import mailuo.workbench.business.knowledge.adapter.out.mongo.MongoProjectMaterials;
import mailuo.workbench.business.knowledge.api.ProjectMaterials.Document;
import mailuo.workbench.business.knowledge.application.*;
import mailuo.workbench.business.knowledge.port.out.ProjectMaterialsStore;
import mailuo.workbench.business.projects.adapter.out.mongo.MongoProjects;
import mailuo.workbench.business.projects.api.ProjectFile;
import mailuo.workbench.business.projects.application.Projects;
import mailuo.workbench.platform.approval.api.*;
import mailuo.workbench.platform.directory.api.DirectoryQuery;
import mailuo.workbench.platform.directory.port.out.DirectoryAdminStore;
import mailuo.workbench.platform.evidence.api.OriginalBlob;
import mailuo.workbench.platform.identity.api.*;
import mailuo.workbench.platform.task.adapter.out.mongo.MongoWorkTasks;
import mailuo.workbench.platform.task.application.WorkTasks;
import mailuo.workbench.platform.task.domain.WorkTask;
import mailuo.workbench.platform.workflow.adapter.out.mongo.MongoSopDefinitions;
import mailuo.workbench.platform.workflow.api.SopDefinition;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import tools.jackson.databind.json.JsonMapper;

@EnabledIfEnvironmentVariable(named = "MAILUO_DIRECTORY_TEST_MONGO", matches = ".+")
class EmployeeListCapabilitiesMongoTests {
  private final Actor employee = new Actor("reader");
  private final Clock clock = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC);
  private final Set<String> rights = new HashSet<>(Set.of(Invoices.READ, "projects.read", "knowledge.read"));
  private final ResourceAccess access = new ResourceAccess() {
    public boolean permits(Actor a, String action, String org, String owner) {
      return a.equals(employee) && rights.contains(action) && "dept".equals(org);
    }
    public void require(Actor a, String action, String org, String owner) {
      if (!permits(a,action,org,owner)) throw new AccessDenied();
    }
  };
  private MongoClient client;
  private MongoDatabase db;
  private AnnotationConfigApplicationContext spring;
  private BusinessCapabilities registry;
  private ResourceContexts sources;
  private MongoInvoices invoices;
  private MongoWorkTasks tasks;
  private MongoProjects projects;
  private MongoProjectMaterials documents;

  private static <T> T example(Class<T> type, InvocationHandler handler) {
    return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
  }
  @BeforeEach void setup() {
    client = MongoClients.create(System.getenv("MAILUO_DIRECTORY_TEST_MONGO"));
    db = client.getDatabase("mailuo_qa_employee_lists_" + UUID.randomUUID().toString().replace("-", ""));
    var json = JsonMapper.builder().build();
    invoices = new MongoInvoices(db,json);
    tasks = new MongoWorkTasks(db);
    var directory = example(DirectoryQuery.class, (p,m,a) -> {
      if (m.getName().equals("findPerson")) return Optional.of(new DirectoryQuery.Person((String)a[0], "测试员工"));
      if (m.getName().equals("organizationNames")) return Map.of("dept", "市场部");
      throw new AssertionError(m);
    });
    var organizations = example(InvoiceSources.class, (p,m,a) -> {
      if (m.getName().equals("departments")) return List.of(new InvoiceSources.Department("dept","可见部门"),
          new InvoiceSources.Department("private","另一个部门"));
      throw new AssertionError(m);
    });
    projects = new MongoProjects(db,json);
    var projectReader = new Projects(projects,null,access,null,null,null,clock);
    documents = new MongoProjectMaterials(db,json);
    var projectsForKnowledge = new KnowledgeConfiguration().knowledgeProjects(projectReader);
    var materialReader = new ProjectMaterialsService(null,projectsForKnowledge,documents,null,null,
        new ProjectKnowledgeAccess(access,employee::equals,(actor,labels)->false),clock);
    var documentSearch = new ResourceContextConfiguration().documentResourceProvider(projectReader,materialReader,documents);
    spring = new AnnotationConfigApplicationContext();
    var beans = spring.getBeanFactory();
    beans.registerSingleton("invoices",new Invoices(invoices,organizations,access,null,clock));
    beans.registerSingleton("tasks",new WorkTasks(tasks,directory,clock,access));
    beans.registerSingleton("documentResourceProvider",documentSearch);
    var definitions = new MongoSopDefinitions(db);
    definitions.register(new SopDefinition("qa-flow", 3, "测试流程", List.of(new SopDefinition.Step("file.submit",1))));
    beans.registerSingleton("sopResourceProvider", new ResourceContextConfiguration().sopResourceProvider(definitions,json));
    var assignments = example(CustomerRelationshipStore.class,(p,m,a)->{
      if (!m.getName().equals("assignedTo") || !employee.employeeId().equals(a[0])) throw new AssertionError(m);
      return "客户".equals(a[2]) ? List.of(new CustomerRelationshipStore.AssignedCustomer("c","客户甲",EdgeType.OWNER,"dept")) : List.of();
    });
    beans.registerSingleton("assignedMarketCustomers", new MarketCustomers(assignments,
        actor -> employee.equals(actor) ? Map.of("position","dept") : Map.of(), directory));
    beans.registerSingleton("approvals",example(Approvals.class,(p,m,a)->{
      if (!m.getName().equals("bySubmitter") || !employee.employeeId().equals(a[0])) throw new AssertionError(m);
      var item = new WorkItem("r","出差申请","出差审批",null,List.of(),null,null);
      return List.of(new Approvals.Request("a","sop",1,0,"step",1,employee.employeeId(),"dept",Instant.EPOCH,
          item,Approvals.Status.RETURNED,"reviewer",Instant.EPOCH,"补充资料",null));
    }));
    var roster = example(DirectoryAdminStore.class,(p,m,a)->switch (m.getName()) {
      case "unavailableForWork" -> false;
      case "appointmentsAt" -> List.of();
      default -> throw new AssertionError(m);
    });
    beans.registerSingleton("standingSops",new StandingSops(roster,null,null,null,clock));
    spring.register(EmployeeListCapabilitiesConfiguration.class);
    spring.refresh();
    registry = new BusinessCapabilities(List.copyOf(spring.getBeansOfType(BusinessCapabilities.Module.class).values()));
    sources = new ResourceContexts(List.copyOf(spring.getBeansOfType(ResourceProvider.class).values()), clock);
  }
  @AfterEach void close() {
    try { if (spring != null) spring.close(); } finally { try { db.drop(); } finally { client.close(); } }
  }
  private Result ask(String id, String question, String subject) {
    return registry.find(id).orElseThrow().prepare(new Request(employee,question,subject,List.of()));
  }

  @Test void discoversPersonalListsAndRechecksTheOwnersCurrentInbox() {
    assertEquals(7,spring.getBeansOfType(BusinessCapabilities.Module.class).size());
    var mine = WorkTask.create("t","回访客户",null,"reader","reader","dept",Instant.EPOCH);
    tasks.create(mine);
    tasks.create(WorkTask.create("other","他人的待办",null,"other","other","dept",Instant.EPOCH));
    var direct = registry.direct("请打开我的待办").orElseThrow();
    var result = direct.prepare(new Request(employee,"请打开我的待办","",List.of()));
    var spoken = registry.direct("我有哪些待办").orElseThrow();
    assertEquals(result,spoken.prepare(new Request(employee,"我有哪些待办","",List.of())));
    assertTrue(result.text().contains("回访客户"));
    assertFalse(result.text().contains("他人的待办"));
    assertEquals(result.text(),sources.resolve(employee,result.references()).resources().getFirst().text());
    assertTrue(sources.authorized(new Actor("other"),result.references()).isEmpty());
    assertTrue(registry.direct("请打开我本周的待办").isEmpty());
    tasks.saveChange(mine.complete("reader",Instant.EPOCH.plusSeconds(1)),mine.version());
    assertTrue(sources.authorized(employee,result.references()).isEmpty());
    assertTrue(ask("task.my_open","我的待办","").text().contains("没有匹配记录"));
    var approved = ask("approval.my_submissions","我提交的审批到了哪一步","");
    assertTrue(approved.text().contains("出差申请，已退回"));
    var standing = ask("workflow.my_standing","我岗位有哪些常设流程","");
    assertEquals(Status.DONE,standing.status());
    assertEquals(standing.references(),sources.authorized(employee,standing.references()));
  }

  @Test void findsPublishedSopVersionsAndEnforcesMarketingPositionOnAssignmentLists() {
    var flow = ask("workflow.published","查找名为测试流程的 SOP","测试流程");
    assertTrue(flow.text().contains("测试流程（qa-flow@3）"),flow.text());
    assertEquals(flow.references(),sources.authorized(employee,flow.references()));
    var assigned = ask("market.my_customers","我分派的客户有哪些","客户");
    assertTrue(assigned.text().contains("客户甲，负责，市场部"),assigned.text());
    assertTrue(sources.authorized(new Actor("former"),assigned.references()).isEmpty());
    var denied = registry.find("market.my_customers").orElseThrow().prepare(new Request(new Actor("former"),"我的客户","",List.of()));
    assertEquals(Status.DENIED,denied.status());
  }

  private void invoice(String number, String org) {
    var data = new InvoiceFile.Data(InvoiceFile.Direction.SALES,false,number,null,"2024-02-20","出票方","客户",
        "100","13","113","CNY",null,null);
    var entry = new InvoiceFile.Entry(number,1,org,"owner",data,InvoiceFile.Status.RECORDED,List.of(),
        "owner",Instant.EPOCH,"owner",Instant.EPOCH,"owner",Instant.EPOCH,null);
    assertTrue(invoices.save(new InvoiceStore.Stored(entry,Map.of()),0));
  }
  @Test void invoiceSearchUsesOriginalKeywordAndCurrentOrganizationGrants() {
    invoice("A-701","dept");
    invoice("A-702","private");
    invoice("B-703","dept");
    var result = ask("invoice.search","替我查发票 A-7","A-7");
    assertTrue(result.text().contains("A-701") && result.text().contains("113.00 CNY"),result.text());
    assertFalse(result.text().contains("A-702") || result.text().contains("B-703"));
    assertEquals(result.references(),sources.authorized(employee,result.references()));
    assertEquals(Status.NEEDS_INPUT,ask("invoice.search","查看发票","B-7").status());
    rights.remove(Invoices.READ);
    assertTrue(sources.authorized(employee,result.references()).isEmpty());
    assertTrue(ask("invoice.search","替我查发票 A-7","A-7").text().contains("没有匹配记录"));
  }

  private void project(String id, String org) {
    var template = new ProjectFile.Template("general",1,"模板",null,List.of(),List.of(),List.of());
    var info = new ProjectFile.Input(1,"项目"+id,org,"owner",null,"general",1,ProjectFile.Status.ACTIVE,Map.of(),Map.of(),List.of());
    assertTrue(projects.insert(new ProjectFile.Project(id,1,info,template,List.of(),"owner",Instant.EPOCH,Instant.EPOCH)));
  }
  private void document(String name, String project, List<String> tags) {
    var doc = new Document(name,project,1,name+".md",name,"content","交付总结","原文",tags,null,"owner",Instant.EPOCH);
    documents.insert(new ProjectMaterialsStore.Stored(doc,new OriginalBlob("1".repeat(64),3),null));
  }
  @Test void documentSearchUsesProjectAndFinancialClassificationWithoutOpeningAKnowledgeSpace() {
    project("visible","dept");
    project("hidden","private");
    document("可见材料","visible",List.of());
    document("财务材料","visible",List.of("财务"));
    document("其他项目材料","hidden",List.of());
    var result = ask("knowledge.search","查知识库中的交付总结","交付总结");
    assertTrue(result.text().contains("可见材料"));
    assertFalse(result.text().contains("财务材料") || result.text().contains("其他项目材料"));
    assertEquals(result.references(),sources.authorized(employee,result.references()));
    rights.remove("projects.read");
    assertTrue(sources.authorized(employee,result.references()).isEmpty());
  }
}
