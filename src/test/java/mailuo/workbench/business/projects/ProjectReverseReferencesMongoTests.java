package mailuo.workbench.business.projects;

import static org.junit.jupiter.api.Assertions.*;
import com.mongodb.client.MongoClients;
import java.time.*;
import java.util.*;
import mailuo.workbench.business.projects.adapter.out.mongo.MongoProjects;
import mailuo.workbench.business.projects.adapter.out.mongo.MongoProjectExecution;
import mailuo.workbench.business.projects.api.ProjectExecution.*;
import mailuo.workbench.business.projects.api.ProjectFile.*;
import mailuo.workbench.business.projects.api.ProjectReferences;
import mailuo.workbench.business.projects.application.ExecuteProjects;
import mailuo.workbench.business.projects.application.Projects;
import mailuo.workbench.business.projects.port.out.ProjectContracts;
import mailuo.workbench.platform.identity.api.*;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import tools.jackson.databind.json.JsonMapper;

class ProjectReverseReferencesMongoTests {
  private final Instant now=Instant.parse("2026-11-26T12:00:00Z");
  private Project project(String id,String organization,String customer,List<ContractLink> contracts) {
    var template=new Template("general",1,"通用",null,List.of(),List.of("启动"),List.of());
    var input=new Input(1,id,organization,"owner",customer,"general",1,Status.ACTIVE,Map.of(),Map.of(),List.of());
    return new Project(id,1,input,template,contracts,"owner",now,now);
  }

  @Test @EnabledIfEnvironmentVariable(named="MAILUO_DIRECTORY_TEST_MONGO",matches=".+")
  void conversationReadsOnlyConfirmedVisibleLinksAndSeparatesReportedFromStageProgress() {
    try (var client = MongoClients.create(System.getenv("MAILUO_DIRECTORY_TEST_MONGO"))) {
      var database = client.getDatabase("mailuo_qa_link_progress_" + UUID.randomUUID().toString().replace("-", ""));
      try {
        var json = JsonMapper.builder().build();
        var files = new MongoProjects(database, json);
        var plans = new MongoProjectExecution(database, json);
        var link = new ContractLink("contract", 2, "主合同", null, "owner", now);
        var draft = project("file", "sales", "customer", List.of(link));
        var fields = List.of(new Field("actual", "项目进度百分比", "执行", Kind.DECIMAL, false, "", List.of()),
            new Field("payment", "付款完成率", "财务", Kind.TEXT, false, "", List.of()),
            new Field("ambiguous", "项目进度", "执行", Kind.TEXT, false, "", List.of()),
            new Field("invalid", "项目完成率", "执行", Kind.TEXT, false, "", List.of()));
        var info = new Input(0, "同名项目", "sales", "owner", "customer", "general", 1, Status.ACTIVE,
            Map.of("actual", "37.50", "payment", "80%", "ambiguous", "0.5", "invalid", "150%"), Map.of(), fields);
        assertTrue(files.insert(new Project(draft.id(), 1, info, draft.template(), draft.contracts(), "owner", now, now)));
        assertTrue(files.insert(project("no-plan", "sales", "customer", List.of(link))));
        assertTrue(files.insert(project("hidden", "other", "customer", List.of(link))));
        assertTrue(files.insert(project("unconfirmed", "sales", "customer", List.of())));
        assertTrue(files.insert(project("legacy-unverified", "sales", "customer",
            List.of(new ContractLink("contract", 2, null, null, null, null)))));
        var updated = now.plusSeconds(100);
        var stages = List.of(
            new Step("s1", "启动", null, StepState.DONE, "owner", "2026-11-20", "2026-11-21", "记录", null),
            new Step("s2", "实施", null, StepState.BLOCKED, "owner", "2026-11-25", null, null, "待签收"),
            new Step("s3", "交付", null, StepState.SKIPPED, "owner", null, null, null, "历史项目"));
        assertTrue(plans.save(new Plan("file", 1, true, stages, "owner", updated), 0));
        var allowed = new HashSet<>(Set.of("sales"));
        var roles = new ResourceAccess() {
          public boolean permits(Actor caller, String action, String org, String owner) {
            return action.equals("projects.read") && allowed.contains(org);
          }
          public void require(Actor caller, String action, String org, String owner) { throw new AssertionError(); }
        };
        var readable = new HashSet<>(Set.of("contract"));
        var contracts = new ProjectContracts() {
          public boolean readableForConversation(Actor caller, String id) { return readable.contains(id); }
          public ContractSummary readableSummary(Actor caller, String id) { throw new AssertionError(); }
          public List<Contract> page(Actor caller, int offset, int limit) { throw new AssertionError(); }
          public Contract requireReadable(Actor caller, String id) { throw new AssertionError("read-only verification required"); }
        };
        var execution = new ExecuteProjects(new Projects(files, null, roles, null, null, contracts, Clock.systemUTC()),
            plans, roles, null, Clock.systemUTC());
        var actor = new Actor("owner");
        var facts = execution.confirmedProgressForConversation(actor, "contract");
        assertEquals(List.of("no-plan", "file"), facts.stream().map(ContractProgressFact::projectId).toList());
        var missing = facts.getFirst();
        assertTrue(missing.stages().isEmpty());
        assertTrue(missing.reportedPercents().isEmpty());
        assertNull(missing.stagePercent());
        assertNull(missing.executionState());
        assertNull(missing.planUpdatedAt());
        var recorded = facts.getLast();
        assertEquals(List.of(new ReportedPercent("项目进度百分比", "37.5")), recorded.reportedPercents());
        assertEquals(now, recorded.projectUpdatedAt());
        assertEquals(66, recorded.stagePercent());
        assertEquals("BLOCKED", recorded.executionState());
        assertEquals(new StageProgress("启动", StepState.DONE, "2026-11-20", "2026-11-21"), recorded.stages().getFirst());
        assertEquals(updated, recorded.planUpdatedAt());
        var cleared = project("file", "sales", "customer", List.of());
        assertTrue(files.replace(new Project("file", 2, cleared.information(), cleared.template(), List.of(), "owner", now, now), 1));
        assertEquals(List.of("no-plan"), execution.confirmedProgressForConversation(actor, "contract").stream()
            .map(ContractProgressFact::projectId).toList());
        allowed.clear();
        assertTrue(execution.confirmedProgressForConversation(actor, "contract").isEmpty());
        readable.clear();
        assertThrows(ProjectReferences.Missing.class, () -> execution.confirmedProgressForConversation(actor, "contract"));
      } finally { database.drop(); }
    }
  }
  @Test @EnabledIfEnvironmentVariable(named="MAILUO_DIRECTORY_TEST_MONGO",matches=".+")
  void indexedReverseLinksBackfillLegacyDataAndRecheckCurrentProjectScope() {
    try(var client=MongoClients.create(System.getenv("MAILUO_DIRECTORY_TEST_MONGO"))) {
      var database=client.getDatabase("mailuo_qa_project_links_"+UUID.randomUUID().toString().replace("-",""));
      try {
        var json=JsonMapper.builder().build();var store=new MongoProjects(database,json);
        var link=new ContractLink("contract",2,"主合同",null,"owner",now);
        assertTrue(store.insert(project("visible","sales","customer",List.of(link))));
        assertTrue(store.insert(project("hidden","other","customer",List.of(link))));
        assertTrue(store.insert(project("unrelated","sales","another-customer",List.of())));
        assertEquals(2,store.related("customer",null,0,10).size());
        assertEquals(2,store.related(null,"contract",0,10).size());
        assertTrue(store.related("another-customer","contract",0,10).isEmpty());
        var allowed=new HashSet<>(Set.of("sales"));
        var access=new ResourceAccess(){
          public boolean permits(Actor actor,String action,String organization,String person){return allowed.contains(organization);}
          public void require(Actor actor,String action,String organization,String person){if(!permits(actor,action,organization,person))throw new AccessDenied();}
        };
        var readableContracts = new HashSet<>(Set.of("contract"));
        var contracts = new ProjectContracts() {
          public boolean readableForConversation(Actor actor, String id) {return readableContracts.contains(id);}
          public ContractSummary readableSummary(Actor actor, String id) { throw new UnsupportedOperationException(); }
          public List<Contract> page(Actor actor, int offset, int limit) { throw new UnsupportedOperationException(); }
          public Contract requireReadable(Actor actor, String id) {
            if (!readableContracts.contains(id)) throw new AccessDenied();
            return new Contract(id, "HT-01", "验收合同", "customer", 2);
          }
        };
        var projects=new Projects(store,null,access,null,null,contracts,Clock.systemUTC());
        var actor = new Actor("owner");
        assertEquals(List.of("visible"), projects.exactNames(actor,List.of("VISIBLE","hidden"),8).stream().map(Summary::id).toList());
        assertTrue(projects.exactNames(actor,List.of("vis"),8).isEmpty());
        assertEquals(List.of("visible"), projects.confirmedForContract(actor,"contract").stream().map(Summary::id).toList());
        assertEquals("HT-01", projects.confirmedContract(actor,"visible","contract").orElseThrow().number());
        assertTrue(projects.confirmedContract(actor,"unrelated","contract").isEmpty());
        readableContracts.clear();
        assertThrows(AccessDenied.class, () -> projects.confirmedForContract(actor,"contract"));
        readableContracts.add("contract");
        assertEquals(List.of("visible"),projects.relatedIds(new Actor("owner"),"customer",null,3));
        allowed.clear();assertTrue(projects.relatedIds(new Actor("owner"),null,"contract",3).isEmpty());
        database.getCollection("projects").updateOne(new Document("_id","visible"),new Document("$unset",new Document("customerId","").append("contractIds","").append("nameKey","")));
        var rebuilt=new MongoProjects(database,json);
        assertEquals(List.of("visible"), rebuilt.namedAfter(List.of("Visible"),"",10).stream().map(Project::id).toList());
        assertEquals(2,rebuilt.related(null,"contract",0,10).size());
        assertEquals(1,rebuilt.find("visible").orElseThrow().version());
        var revised=project("visible","sales","another-customer",List.of());
        assertTrue(rebuilt.replace(new Project(revised.id(),2,revised.information(),revised.template(),revised.contracts(),revised.createdBy(),now,now),1));
        assertEquals(List.of("hidden"),rebuilt.related(null,"contract",0,10).stream().map(Project::id).toList());
      } finally {database.drop();}
    }
  }
}
