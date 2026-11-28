package mailuo.workbench.bootstrap.http;

import static org.junit.jupiter.api.Assertions.*;

import com.mongodb.ConnectionString;
import com.mongodb.client.*;
import java.time.Clock;
import java.util.*;
import mailuo.workbench.ai.conversation.adapter.out.mongo.MongoAgentConversations;
import mailuo.workbench.ai.conversation.api.ResourceContext.*;
import mailuo.workbench.ai.conversation.application.*;
import mailuo.workbench.ai.conversation.application.BusinessCapabilities.*;
import mailuo.workbench.ai.conversation.domain.ActionDraft;
import mailuo.workbench.ai.conversation.domain.AgentConversation.Turn;
import mailuo.workbench.ai.conversation.port.out.ResourceProvider;
import mailuo.workbench.bootstrap.ops.WorkstationDirectoryWriter;
import mailuo.workbench.business.projects.api.ContractProjectAction;
import mailuo.workbench.business.projects.api.ProjectFile;
import mailuo.workbench.business.projects.adapter.out.mongo.MongoProjects;
import mailuo.workbench.business.projects.application.ContractProjectActions;
import mailuo.workbench.business.projects.application.Projects;
import mailuo.workbench.business.projects.port.out.ProjectContracts;
import mailuo.workbench.platform.identity.api.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.mock.web.MockHttpServletRequest;
import tools.jackson.databind.json.JsonMapper;

/** Calls the production controller methods with synthetic employees and one disposable Mongo database per test. */
@EnabledIfEnvironmentVariable(named="MAILUO_DIRECTORY_TEST_MONGO",matches=".+")
class ProtocolFivePublicationMongoTests {
  private static final String READ = "看一下我的待办事项";
  private static final String ACTION = "帮我给项目追加一条交接备注";
  private static final String UNKNOWN = "核对库存弹性指数";
  private static final String PROMPT = READ + "；" + ACTION + "；" + UNKNOWN;
  private static final Ref TASK = new Ref("TASK","test-task");
  private static final Ref PROJECT = new Ref("PROJECT","test-project");
  private static final Ref CONTRACT = new Ref("CONTRACT","test-contract");
  private static final String TASK_TEXT = "独立待办结果甲";
  private static final String PRIVATE_NOTE = "已收内部签收凭证";
  private final Definition list = new Definition("task.my_open","待办","查本人待办",false,List.of(),List.of(),Mode.READ,List.of("我的待办"));
  private final Set<Ref> visible = new HashSet<>(List.of(TASK,PROJECT,CONTRACT));
  private final Identity identity = token -> new Actor(token);
  private final MockHttpServletRequest request = new MockHttpServletRequest();
  private final Clock clock = Clock.systemUTC();
  private MongoClient writerClient, readerClient;
  private MongoDatabase db;
  private AgentConversations conversations, reopened;
  private ResourceContexts resources;
  private String chat;
  private int reads;

  @BeforeEach void open() {
    var connection = System.getenv("MAILUO_DIRECTORY_TEST_MONGO");
    writerClient = MongoClients.create(connection);
    readerClient = MongoClients.create(connection);
    db = writerClient.getDatabase("mailuo_qa_protocol5_" + UUID.randomUUID().toString().replace("-",""));
    var store = new MongoAgentConversations(db);
    store.initializeIndexes();
    conversations = new AgentConversations(store,clock);
    reopened = new AgentConversations(new MongoAgentConversations(readerClient.getDatabase(db.getName())),clock);
    chat = conversations.create("owner","隔离复合查询").id();
    request.addHeader("Authorization","Bearer owner");
    resources = new ResourceContexts(List.of(provider(TASK),provider(PROJECT),provider(CONTRACT)),clock);
  }
  @AfterEach void clean() {
    try { if (db != null) db.drop(); } finally {
      if (readerClient != null) readerClient.close();
      if (writerClient != null) writerClient.close();
    }
  }
  private ResourceProvider provider(Ref ref) {
    return new ResourceProvider() {
      public String kind() { return ref.kind(); }
      public List<Label> search(Actor actor,String text,int limit) { return List.of(); }
      public Summary resolve(Actor actor,String id) {
        if (!"owner".equals(actor.employeeId()) || !ref.id().equals(id) || !visible.contains(ref)) throw new AgentConversations.Missing();
        return new Summary(new Label(ref,ref.id(),"",List.of(),1),ref.equals(TASK) ? TASK_TEXT : "测试项目摘要");
      }
    };
  }
  private GeneralTurnController endpoint(TurnIntent.Interpreter classifier) {
    BusinessCapabilities.Module module = () -> List.of(new Registration(list, req -> {
      reads++;
      var current = resources.primary(req.actor(),TASK);
      return Result.read(current.text(),List.of(ResourceContexts.primaryEvidence(current)));
    }));
    var verifier = new FinalizeTurn(null,conversations,null,resources);
    var planner = new TurnPlanner(new PrepareTurn(null),classifier,null,resources,verifier,null,null,new BusinessCapabilities(List.of(module)));
    return new GeneralTurnController(identity,new GeneralTurns(conversations,planner,verifier,clock));
  }
  private GeneralTurns.Plan prepare(GeneralTurnController endpoint,String prompt) {
    return endpoint.prepare(request,chat,new GeneralTurnController.Input(prompt,List.of(),5,List.of()));
  }
  private Turn publish(GeneralTurnController endpoint,GeneralTurns.Plan plan,WorkPublication.Input... inputs) {
    return endpoint.publish(request,chat,plan.turnId(),new GeneralTurnController.Completion(List.of(inputs)));
  }
  private ActionDraft note(String text) {
    return new ActionDraft("PROJECT_NOTE",Map.of("projectId",PROJECT.id(),"projectName","隔离项目",
        "stepId","s","stageTitle","复核","version","1","note",text));
  }
  private WorkPublication.Input completed(int index,String body) {
    return new WorkPublication.Input(index,"提交一张待核对卡","isolated-harness",List.of(PROJECT),note(body),false,null,List.of(),false,false);
  }
  private AgentConversationController.ReadView read() {
    return new AgentConversationController(reopened,identity,null,resources,new PrepareTurn(null)).get(request,chat);
  }
  private GeneralTurnController mixed() {
    return endpoint((actor,text,context) -> {
      assertEquals(PROMPT,text);
      return new TurnIntent.Decision("facts.batch","",List.of(new TurnIntent.Step(READ,list.id(),"",null,list),
          new TurnIntent.Step(ACTION,"action.project_note",""),
          new TurnIntent.Step(UNKNOWN,"conversation.unsupported","",null,null,
              new TurnIntent.Diagnostic(TurnIntent.Gap.METRIC,"库存弹性指数",List.of()))));
    });
  }
  @Test void mixedPreparePublishRetryAndReloadPreserveExactlyOneUnconfirmedCard() {
    var endpoint = mixed();
    var plan = prepare(endpoint,PROMPT);
    assertNotNull(plan.turnId());
    assertEquals(List.of(1),plan.steps().stream().map(GeneralTurns.ClientStep::index).toList());
    assertEquals("action.project_note",plan.steps().getFirst().capability());
    assertTrue(reopened.get("owner",chat).turns().isEmpty());
    assertThrows(IllegalArgumentException.class,()->publish(endpoint,plan,completed(0,PRIVATE_NOTE)));
    assertTrue(reopened.get("owner",chat).turns().isEmpty());
    var first = publish(endpoint,plan,completed(1,PRIVATE_NOTE));
    var retry = publish(endpoint,plan,completed(1,PRIVATE_NOTE));
    assertEquals(first,retry);
    assertEquals(List.of(first),reopened.get("owner",chat).turns());
    assertEquals(List.of(READ,ACTION,UNKNOWN),first.parts().stream().map(Turn::prompt).toList());
    assertEquals(3,first.parts().stream().map(Turn::id).distinct().count());
    assertNull(first.actionDraft());
    assertEquals(TASK_TEXT,first.parts().getFirst().response());
    var card = first.parts().get(1);
    assertEquals(note(PRIVATE_NOTE),card.actionDraft());
    assertEquals(List.of(PROJECT),card.references());
    assertTrue(card.response().contains("核对后确认"));
    assertTrue(first.parts().getLast().response().contains("库存弹性指数"));
    assertEquals(card,reopened.get("owner",chat).actionTurn(card.id()));
    assertNull(reopened.get("owner",chat).actionTurn(first.parts().getFirst().id()).actionDraft());
    assertThrows(IllegalStateException.class,()->publish(endpoint,plan,completed(1,"不同的待确认事项")));
    assertEquals(List.of(first),read().turns());
    visible.remove(PROJECT);
    var filtered = read().turns().getFirst();
    assertEquals(List.of(READ,UNKNOWN),filtered.parts().stream().map(Turn::prompt).toList());
    assertFalse(filtered.response().contains("已生成办理卡"));
    assertFalse(filtered.references().contains(PROJECT));
    assertEquals(1,reopened.get("owner",chat).turns().size());
  }

  @Test void sparseNativeWireShapesDeserializeAndPublishWithoutUnrelatedFlags() {
    var mapper=JsonMapper.builder().build();
    var envelope=mapper.readValue("""
        {"steps":[{"index":1,"response":"待核对的本项","modelId":"qa-company-model",
          "references":[{"kind":"PROJECT","id":"test-project"}]}]}
        """,GeneralTurnController.Completion.class);
    var input=envelope.steps().getFirst();
    assertFalse(input.failed());
    assertFalse(input.available());
    assertFalse(input.overflow());
    var handler=mixed();
    var saved=handler.publish(request,chat,prepare(handler,PROMPT).turnId(),envelope);
    assertEquals(3,saved.parts().size());
    assertNull(saved.parts().get(1).actionDraft());
    assertEquals(TASK_TEXT,saved.parts().getFirst().response());
    var failure=mapper.readValue("""
        {"index":1,"failed":true,"failureStatus":403}
        """,WorkPublication.Input.class);
    assertTrue(failure.failed());
    assertFalse(failure.available());
    var lookup=mapper.readValue("""
        {"index":1,"suggestions":[],"available":true,"overflow":false}
        """,WorkPublication.Input.class);
    assertTrue(lookup.available());
    assertFalse(lookup.failed());
    assertThrows(tools.jackson.core.JacksonException.class,()->mapper.readValue(
        "{\"response\":\"missing step coordinate\"}",WorkPublication.Input.class));
  }

  @Test void invalidToolPayloadCannotSuppressOtherVerifiedResultsOrCreateAnAction() {
    var endpoint=mixed();
    var plan=prepare(endpoint,PROMPT);
    var malformed=new WorkPublication.Input(1,"","isolated-harness",List.of(PROJECT),note(PRIVATE_NOTE),false,null,List.of(),false,false);
    var saved=publish(endpoint,plan,malformed);
    assertEquals(3,saved.parts().size());
    assertTrue(saved.parts().getFirst().references().size()>0);
    assertTrue(saved.parts().get(1).response().contains("未采用"));
    assertNull(saved.parts().get(1).actionDraft());
    assertFalse(saved.response().contains(PRIVATE_NOTE));
    assertEquals(saved.response(),read().turns().getFirst().response());
  }

  @Test void onlySavedContractCardCanConfirmAndReplayingItLinksTheSameProjectOnce() {
    String action = "为这份合同关联项目";
    var endpoint = endpoint((actor,text,context)->new TurnIntent.Decision("facts.batch","",List.of(
        new TurnIntent.Step(UNKNOWN,"conversation.unsupported",""),
        new TurnIntent.Step(action,"action.contract_project",""))));
    var input = new GeneralTurnController.Input(UNKNOWN+"；"+action,List.of(CONTRACT),5,List.of());
    var saved = publish(endpoint,endpoint.prepare(request,chat,input));
    assertEquals(2,saved.parts().size());
    var card = saved.parts().get(1);
    assertEquals(ActionDraft.CONTRACT_PROJECT,card.actionDraft().kind());
    var store = new MongoProjects(db,JsonMapper.builder().build());
    var template = new ProjectFile.Template("general",1,"模板",null,List.of(),List.of(),List.of());
    var info = new ProjectFile.Input(1,"待关联合同项目","dept","owner",null,"general",1,
        ProjectFile.Status.ACTIVE,Map.of("contractNumber","TEST-17"),Map.of(),List.of());
    assertTrue(store.insert(new ProjectFile.Project(PROJECT.id(),1,info,template,List.of(),"owner",clock.instant(),clock.instant())));
    var grants = new ResourceAccess() {
      public boolean permits(Actor actor,String action,String org,String owner) { return actor.employeeId().equals("owner") && org.equals("dept"); }
      public void require(Actor actor,String action,String org,String owner) { if (!permits(actor,action,org,owner)) throw new AccessDenied(); }
    };
    var projects = new Projects(store,null,grants,null,null,null,clock);
    var contracts = new ProjectContracts() {
      public List<Contract> page(Actor actor,int offset,int limit) { throw new AssertionError("must use saved contract"); }
      public Contract requireReadable(Actor actor,String id) { return new Contract(id,"TEST-17","隔离合同",null,1); }
      public ProjectFile.ContractSummary readableSummary(Actor actor,String id) { throw new AssertionError("must use saved contract"); }
      public boolean readableForConversation(Actor actor,String id) { return id.equals(CONTRACT.id()) && visible.contains(CONTRACT); }
    };
    var actions = new ContractProjectActions(projects,store,contracts,null,null,null);
    var lock = new WorkstationDirectoryWriter(new ConnectionString("mongodb://localhost/"+db.getName()));
    var confirmation = new ContractProjectActionController(identity,reopened,resources,actions,lock);
    var choice = new ContractProjectAction.Choice(ContractProjectAction.Mode.LINK,1L,PROJECT.id(),1L,null,null,true);
    assertThrows(AgentConversations.Missing.class,()->confirmation.confirm(request,chat,saved.id(),choice));
    assertThrows(AgentConversations.Missing.class,()->confirmation.confirm(request,chat,saved.parts().getFirst().id(),choice));
    assertTrue(store.find(PROJECT.id()).orElseThrow().contracts().isEmpty());
    var receipt = confirmation.confirm(request,chat,card.id(),choice);
    assertEquals(CONTRACT.id(),receipt.contractId());
    assertEquals(PROJECT.id(),receipt.projectId());
    assertEquals(receipt,confirmation.confirm(request,chat,card.id(),choice));
    assertEquals(1,store.find(PROJECT.id()).orElseThrow().contracts().size());
    visible.remove(CONTRACT);
    assertThrows(AgentConversations.Missing.class,()->confirmation.confirm(request,chat,card.id(),choice));
  }

  private GeneralTurnController quotaFailure() {
    return endpoint((a,text,c)->{ throw new TurnIntent.Unavailable(TurnIntent.Failure.DAILY_QUOTA); });
  }
  @Test void dailyLimitRetainsOnlyTheIndependentlyVerifiableRead() {
    var endpoint = quotaFailure();
    var plan = prepare(endpoint,"我的待办；核对库存弹性指数");
    var answer = publish(endpoint,plan);
    assertEquals(2,answer.parts().size());
    assertEquals(TASK_TEXT,answer.parts().getFirst().response());
    assertEquals(1,answer.parts().getFirst().references().size());
    assertTrue(answer.parts().getLast().response().contains("额度"));
    assertTrue(answer.parts().getLast().references().isEmpty());
    assertNull(answer.parts().getLast().actionDraft());
    assertEquals(List.of(answer),read().turns());
  }
  private void assertNoBroadAnswer(String prompt) {
    var endpoint = quotaFailure();
    try {
      var plan = prepare(endpoint,prompt);
      if (plan.turnId()!=null) {
        var saved = publish(endpoint,plan);
        assertFalse(saved.response().contains(TASK_TEXT),prompt+" -> "+saved.response());
        assertTrue(saved.references().isEmpty());
      }
    } catch (TurnIntent.Unavailable expected) { assertEquals(TurnIntent.Failure.DAILY_QUOTA,expected.reason()); }
    assertEquals(0,reads,"不得用无筛选的本人待办替代受条件限制的问题");
  }
  @Test void quotaFailureHonorsExplicitConditions() {
    assertNoBroadAnswer("如果本周有到期事项；我的待办");
  }
  @Test void quotaFailureHonorsTrailingScopeInConversationalOrder() {
    assertNoBroadAnswer("我的待办；但请只看本周到期的");
  }
}
