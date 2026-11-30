package mailuo.workbench.bootstrap.wiring;

import static org.junit.jupiter.api.Assertions.*;

import com.mongodb.client.MongoClients;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import mailuo.workbench.ai.conversation.api.ResourceContext.Ref;
import mailuo.workbench.ai.conversation.api.ResourceContext;
import mailuo.workbench.ai.conversation.application.AgentConversations;
import mailuo.workbench.ai.conversation.application.BusinessCapabilities;
import mailuo.workbench.ai.conversation.application.DirectoryQuestion;
import mailuo.workbench.ai.conversation.application.DesktopIntents;
import mailuo.workbench.ai.conversation.application.FinalizeTurn;
import mailuo.workbench.ai.conversation.application.PrepareTurn;
import mailuo.workbench.ai.conversation.application.ResourceContexts;
import mailuo.workbench.ai.conversation.application.ScopedTurns;
import mailuo.workbench.ai.conversation.application.TurnIntent;
import mailuo.workbench.ai.conversation.application.TurnPlanner;
import mailuo.workbench.ai.conversation.port.out.ResourceProvider;
import mailuo.workbench.business.projects.adapter.out.mongo.MongoProjects;
import mailuo.workbench.business.projects.api.ProjectFile.*;
import mailuo.workbench.business.projects.application.Projects;
import mailuo.workbench.platform.directory.adapter.out.mongo.MongoDirectory;
import mailuo.workbench.platform.directory.application.DirectoryEditor;
import mailuo.workbench.platform.directory.application.WorkplaceDirectory;
import mailuo.workbench.platform.directory.domain.EmployeeProfile;
import mailuo.workbench.platform.identity.api.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import tools.jackson.databind.json.JsonMapper;

@EnabledIfEnvironmentVariable(named="MAILUO_DIRECTORY_TEST_MONGO", matches=".+")
class EmployeeOwnedProjectsMongoTests {
  private static List<String> targetsOfferedAfter(Actor actor, List<Ref> previous, ResourceContexts resources,
      FinalizeTurn verifier, BusinessCapabilities catalog) {
    var seen = new java.util.concurrent.atomic.AtomicReference<List<String>>();
    var planner = new TurnPlanner(new PrepareTurn(null),(reader, prompt, context) -> {
      seen.set(context.previousTargetKinds());
      return new TurnIntent.Decision("conversation.clarify","");
    },null,resources,verifier,null,null,catalog);
    planner.withVerifiedHistory(previous).planScoped(actor,"请继续核对资料。",List.of(),"CONTRACT_INTAKE",List.of());
    return Objects.requireNonNull(seen.get());
  }

  private static Project project(String id, String name, String organization, String owner, long version) {
    var template = new Template("general", 1, "通用", null, List.of(), List.of(), List.of());
    var info = new Input(version, name, organization, owner, null, template.id(), template.version(),
        Status.ACTIVE, Map.of(), Map.of(), List.of());
    return new Project(id, version, info, template, List.of(), "10", Instant.EPOCH, Instant.EPOCH);
  }

  private static ScopedTurns.Result submit(ScopedTurns turns, ScopedTurns.Scope scope, ScopedTurns.Result challenge, String answer) {
    assertEquals("INFER",challenge.mode());
    var inference = challenge.inference();
    var request = new TurnIntent.InferenceRequest(inference.modelId(),inference.system(),inference.user(),inference.maxTokens());
    var completion = new DesktopIntents.Completion(answer,answer,"stop");
    turns.complete(scope,challenge.turnId(),inference.attempt(),request,()->completion);
    return turns.resume(scope,challenge.turnId(),new DesktopIntents.Submission(inference.attempt(),answer,"stop",null));
  }

  private static void checkLiteralReview(ScopedTurns.Scope scope, javax.crypto.SecretKey key, TurnPlanner seedPlanner,
      BusinessCapabilities catalog, ResourceContexts resources, FinalizeTurn verifier) {
    var signed = new ScopedTurns(seedPlanner,key).plan(scope,"核对 19 负责的项目",List.of(),List.of(),null).contextReceipt();
    assertFalse(signed.references().isEmpty());
    var definition = catalog.find("project.owned_by_employee").orElseThrow().definition();
    var classifier = new TurnIntent.Interpreter() {
      public TurnIntent.Decision interpret(Actor actor,String input,TurnIntent.Context context) { throw new AssertionError(); }
      public TurnIntent.Decision interpret(Actor actor,String input,TurnIntent.Context context,TurnIntent.Exchange exchange) {
        String literal = exchange.complete(new TurnIntent.InferenceRequest("fixture","classify",input,100));
        if (literal.equals("retry")) literal = exchange.complete(new TurnIntent.InferenceRequest("fixture","correct",input,100));
        if (literal.startsWith("invalid:"))
          throw new TurnIntent.InvalidProposal(new TurnIntent.MissingObject("EMPLOYEE",List.of(literal.substring(8))));
        if (literal.equals("denied")) throw new TurnIntent.Unavailable(TurnIntent.Failure.NOT_AUTHORIZED);
        return new TurnIntent.Decision(definition.id(),literal,List.of(),null,definition);
      }
      public TurnIntent.ObjectSourceChoice reviewObjectSource(Actor actor,TurnIntent.ObjectSourceReview review,TurnIntent.Exchange exchange) {
        assertEquals("EMPLOYEE",review.kind()); assertEquals(definition.id(),review.capability());
        return TurnIntent.ObjectSourceChoice.valueOf(exchange.complete(new TurnIntent.InferenceRequest("fixture","source",review.literal(),32)));
      }
    };
    var planner = new TurnPlanner(new PrepareTurn(null),classifier,null,resources,verifier,null,null,catalog);
    var turns = new ScopedTurns(planner,key);
    for (var test : List.of(
        List.of("他","PREVIOUS","由10创建但由19负责"),
        List.of("同音员公","LITERAL","无法唯一核对「同音员公」"),
        List.of("另一位","ASK","请确认本次要查的对象"),
        List.of("同名员工","","无法唯一核对「同名员工」"),
        List.of("10","","人事系统上线"))) {
      String literal = test.get(0), choice = test.get(1);
      var start = turns.prepareDesktop(scope,"核对" + literal + "负责的项目",List.of(),List.of(),null,null,signed);
      var result = submit(turns,scope,start,literal);
      if (!choice.isEmpty()) {
        assertEquals(2,result.inference().attempt()); assertEquals("source",result.inference().system());
        assertEquals(start.turnId(),result.turnId());
        result = submit(turns,scope,result,choice);
      }
      assertEquals("ANSWER",result.mode()); assertTrue(result.reply().contains(test.get(2)),result.reply());
      if (choice.equals("PREVIOUS")) assertFalse(result.references().isEmpty());
      else assertFalse(result.reply().contains("由10创建但由19负责"));
    }
    String prompt = "他负责哪个项目？";
    var noProof = turns.prepareDesktop(scope,prompt,List.of(),signed.references(),null,null,null);
    assertTrue(submit(turns,scope,noProof,"他").reply().contains("无法唯一核对"));
    var first = turns.prepareDesktop(scope,prompt,List.of(),List.of(),null,null,signed);
    var repaired = submit(turns,scope,first,"retry");
    assertEquals("correct",repaired.inference().system());
    assertTrue(submit(turns,scope,repaired,"他").reply().contains("无法唯一核对"));
    for (var literal : List.of("这位同事","同名员工","19")) {
      var start=turns.prepareDesktop(scope,"查"+literal+"负责的项目",List.of(),List.of(),null,null);
      var result=submit(turns,scope,start,"invalid:"+literal);
      assertTrue(result.references().isEmpty());
      if (literal.equals("这位同事")) assertTrue(result.reply().contains("尚未执行，请明确要查询的员工姓名或编号"));
      else assertTrue(result.reply().contains("未能生成可核对的办理计划"));
    }
    var unauthorized=turns.prepareDesktop(scope,prompt,List.of(),List.of(),null,null);
    assertEquals(TurnIntent.Failure.NOT_AUTHORIZED,assertThrows(TurnIntent.Unavailable.class,()->submit(turns,scope,unauthorized,"denied")).reason());
  }

  @Test void authorizedEmployeeProjectsExcludeOtherOwnersAndInaccessibleRowsAndRevalidateAnEmptyResult() {
    try (var client = MongoClients.create(System.getenv("MAILUO_DIRECTORY_TEST_MONGO"))) {
      var db = client.getDatabase("mailuo_qa_owned_projects_" + UUID.randomUUID().toString().replace("-", ""));
      try {
        var reader = new Actor("reader");
        var orgs = new HashSet<>(List.of("visible"));
        var access = new ResourceAccess() {
          public boolean permits(Actor actor, String action, String org, String owner) {
            return reader.equals(actor) && action.equals("projects.read") && orgs.contains(org);
          }
          public void require(Actor actor, String action, String org, String owner) {
            if (!permits(actor, action, org, owner)) throw new AccessDenied();
          }
        };
        var clock = Clock.systemUTC();
        var dir = new MongoDirectory(db);
        var editor = new DirectoryEditor(dir, clock);
        editor.ensureOrganization("visible", "业务部", null);
        var inWork = new EmployeeProfile("visible", null, EmployeeProfile.EmploymentStatus.ACTIVE, null, null, null,
            List.of(), List.of(), null);
        for (String id : List.of("reader", "10", "19"))
          editor.ensurePerson(id, id.equals("reader") ? "查询人" : "同名员工", inWork);
        var employees = new WorkplaceDirectory(dir, Set::of, clock);
        var store = new MongoProjects(db, JsonMapper.builder().build());
        var projects = new Projects(store, null, access, dir, null, null, clock);
        var records = new ResourceProvider() {
          public String kind() { return "PROJECT"; }
          public List<ResourceContext.Label> search(Actor actor, String text, int limit) { return List.of(); }
          public ResourceContext.Summary resolve(Actor actor, String id) {
            try {
              var p = projects.requireReadable(actor, id);
              var label = new ResourceContext.Label(new Ref(kind(), id), p.information().name(), "", List.of(), p.version());
              return new ResourceContext.Summary(label, p.information().name());
            } catch (mailuo.workbench.business.projects.api.ProjectReferences.Missing missing) { throw new AgentConversations.Missing(); }
          }
        };
        var capability = new EmployeeOwnedProjects(projects, employees, records);
        var catalog = new BusinessCapabilities(List.of(capability));
        var reg = catalog.find("project.owned_by_employee").orElseThrow();
        assertEquals(List.of("EMPLOYEE"), reg.definition().targetKinds());
        var directory = new DirectoryAnswerSource(employees);
        var resources = new ResourceContexts(List.of(capability, records, directory), clock);
        // A matching employee can own inaccessible rows before the first visible page.
        for (int i=0;i<50;i++) assertTrue(store.insert(project("A"+i, "受限计划", "restricted", "10", 1)));
        assertTrue(store.insert(project("B", "人事系统上线", "visible", "10", 1)));
        assertTrue(store.insert(project("C", "由10创建但由19负责", "visible", "19", 1)));
        var target = new Ref("EMPLOYEE","10");
        var query = new BusinessCapabilities.Request(reader, "他负责哪个项目？", "", List.of(), false, target);
        var answer = reg.prepare(query);
        assertEquals(BusinessCapabilities.Status.DONE,answer.status());
        assertTrue(answer.text().contains("同名员工（员工编号 10）负责 1 个项目"));
        assertTrue(answer.text().contains("人事系统上线"));
        assertFalse(answer.text().contains("受限计划")); assertFalse(answer.text().contains("由19负责"));
        assertTrue(answer.references().contains(new Ref("PROJECT","B")));
        assertTrue(answer.references().contains(ResourceContexts.primaryEvidence(records.primary(reader,"B"))));
        var identity = directory.resolveQuestion(reader,new DirectoryQuestion(DirectoryQuestion.Kind.PERSON_ID,"10")).summary().label().reference();
        var interpreter = (TurnIntent.Interpreter) (actor, prompt, context) -> {
          assertTrue(context.previousTargetKinds().contains("EMPLOYEE"));
          return new TurnIntent.Decision(reg.definition().id(),"",List.of(),null,reg.definition(),null,null,null,null,
              new TurnIntent.Target(TurnIntent.TargetSource.PREVIOUS,"EMPLOYEE"));
        };
        var verifier = new FinalizeTurn(null,null,directory,resources);
        var planner = new TurnPlanner(new PrepareTurn(null),interpreter,null,resources,verifier,null,null,catalog);
        var throughPlanner = planner.withVerifiedHistory(List.of(identity)).planScoped(reader,"他负责哪个项目？",List.of(),"CONTRACT_INTAKE",List.of());
        assertEquals(answer.text(),throughPlanner.reply());
        assertTrue(throughPlanner.references().contains(identity));
        assertTrue(throughPlanner.references().containsAll(answer.references()));
        var namedPlanner = new TurnPlanner(new PrepareTurn(null), new TurnIntent.Interpreter() {
          public TurnIntent.Decision interpret(Actor actor,String input,TurnIntent.Context context) {
            return new TurnIntent.Decision(reg.definition().id(),input.contains("同名员工") ? "同名员工" : "19",
                List.of(),null,reg.definition(),null,null,null,null,null);
          }
          public TurnIntent.Decision interpret(Actor actor,String input,TurnIntent.Context context,TurnIntent.Exchange exchange) {
            if (context.awaitingInput()) {
              assertEquals(reg.definition().id(),context.previousCapability());
              exchange.complete(new TurnIntent.InferenceRequest("test","绑定上轮待答参数",input,128));
              return new TurnIntent.Decision(reg.definition().id(),input,List.of(),null,reg.definition());
            }
            exchange.complete(new TurnIntent.InferenceRequest("test","无待答参数",input,128));
            assertTrue(context.previousCapability().isEmpty());
            return new TurnIntent.Decision("conversation.clarify","");
          }
        },null,resources,verifier,null,null,catalog);
        var named = namedPlanner.withVerifiedHistory(List.of(identity)).planScoped(reader,"请核对 19 担任负责人的项目记录。",
            List.of(),"CONTRACT_INTAKE",List.of());
        assertTrue(named.reply().contains("由10创建但由19负责"));
        assertFalse(named.reply().contains("人事系统上线"));
        assertTrue(named.references().contains(directory.resolveQuestion(reader,DirectoryQuestion.person("19")).summary().label().reference()));
        var ambiguous = namedPlanner.withVerifiedHistory(List.of(identity)).planScoped(reader,"请核对同名员工担任负责人的项目记录。",
            List.of(),"CONTRACT_INTAKE",List.of());
        assertTrue(ambiguous.reply().contains("无法唯一核对"));
        assertFalse(ambiguous.reply().contains("人事系统上线"));
        var scope = new ScopedTurns.Scope(reader,"CONTRACT_INTAKE","contract-a",true);
        var key = new javax.crypto.spec.SecretKeySpec(new byte[32],"HmacSHA256");
        checkLiteralReview(scope,key,namedPlanner,catalog,resources,verifier);
        var slot = new ScopedTurns(namedPlanner,key).plan(scope,"请核对同名员工担任负责人的项目记录。",List.of(),List.of(),null).contextReceipt();
        assertEquals(reg.definition().id(),slot.awaitingOperation());
        var reopened = new ScopedTurns(namedPlanner,key);
        assertTrue(submit(reopened,scope,reopened.prepareDesktop(scope,"19",List.of(),List.of(),null,null,slot),"19").reply().contains("由10创建但由19负责"));
        var different = new ScopedTurns.Scope(reader,"CONTRACT_INTAKE","contract-b",true);
        assertFalse(submit(reopened,different,reopened.prepareDesktop(different,"19",List.of(),List.of(),null,null,slot),"19").reply().contains("由10创建但由19负责"));
        var forged = new ScopedTurns.ContextReceipt(slot.references(),slot.signature(),slot.turnId(),"resource.project");
        assertFalse(submit(reopened,scope,reopened.prepareDesktop(scope,"19",List.of(),List.of(),null,null,forged),"19").reply().contains("由10创建但由19负责"));
        assertEquals(Set.of("PROJECT","EMPLOYEE"),Set.copyOf(targetsOfferedAfter(reader,throughPlanner.references(),resources,verifier,catalog)));
        assertEquals(answer.text(), resources.resolve(reader,answer.references()).resources().getFirst().text());
        assertTrue(resources.authorized(new Actor("19"), answer.references()).isEmpty());
        assertEquals(BusinessCapabilities.Status.NEEDS_INPUT, reg.prepare(new BusinessCapabilities.Request(
            reader,"他负责哪个项目？","10",List.of())).status());
        assertEquals(BusinessCapabilities.Status.NEEDS_INPUT, reg.prepare(new BusinessCapabilities.Request(
            reader,"他负责哪个项目？","",List.of(),false,new Ref("PROJECT","B"))).status());
        assertEquals(BusinessCapabilities.Status.UNAVAILABLE, reg.prepare(new BusinessCapabilities.Request(
            reader,"他负责哪个项目？","",List.of(),false,new Ref("EMPLOYEE","absent"))).status());
        orgs.clear();
        assertTrue(resources.authorized(reader,answer.references()).isEmpty());
        var zero = reg.prepare(query);
        assertTrue(zero.text().contains("当前可见")); assertTrue(zero.text().contains("0 个"));
        assertEquals(1,zero.references().size());
        assertFalse(targetsOfferedAfter(reader,zero.references(),resources,verifier,catalog).contains("PROJECT"));
        assertEquals(zero.references(),resources.authorized(reader,zero.references()));
        orgs.add("visible");
        assertTrue(resources.authorized(reader,zero.references()).isEmpty());
        assertTrue(store.insert(project("D", "业务归档", "visible", "10", 1)));
        var several = reg.prepare(query);
        assertTrue(several.text().contains("负责 2 个项目")); assertTrue(several.text().contains("业务归档"));
        assertEquals(1,several.references().size());
        assertEquals(several.references(),resources.authorized(reader,several.references()));
        assertFalse(targetsOfferedAfter(reader,several.references(),resources,verifier,catalog).contains("PROJECT"));
        assertTrue(store.replace(project("D", "业务归档", "visible", "19", 2),1));
        assertTrue(store.replace(project("B", "人事系统上线", "visible", "19", 2),1));
        assertEquals(zero.text(),reg.prepare(query).text());
      } finally { db.drop(); }
    }
  }
}
