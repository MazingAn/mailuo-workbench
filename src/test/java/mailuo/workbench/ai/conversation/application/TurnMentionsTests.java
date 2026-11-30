package mailuo.workbench.ai.conversation.application;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Clock;
import java.util.*;
import mailuo.workbench.ai.conversation.api.ResourceContext.*;
import mailuo.workbench.ai.conversation.port.out.ResourceProvider;
import mailuo.workbench.platform.identity.api.*;
import org.junit.jupiter.api.Test;

class TurnMentionsTests {
  final Actor actor = new Actor("test");
  final Set<Ref> forbidden = new HashSet<>();
  final Map<String,Integer> batches = new HashMap<>();
  static Label label(String kind, String id, String title, String detail) {
    return new Label(new Ref(kind,id),title,detail,List.of(),1);
  }
  final Label bridge = label("PROJECT","a","岚河巡检","工程");
  final Label client = label("CUSTOMER","b","青桐智造","C-0213");
  final Label contract = label("CONTRACT","c","设备订购协议","HT-2027-X3");
  final Label near = label("PROJECT","d","岚河巡检二期","另一项目");

  TurnMentions mentions(Label... labels) {
    return new TurnMentions(contexts(labels));
  }

  private ResourceContexts contexts(Label... labels) {
    var providers = new ArrayList<ResourceProvider>();
    for (String kind : List.of("PROJECT","CONTRACT","CUSTOMER")) providers.add(new ResourceProvider() {
      public String kind() { return kind; }
      public List<Label> search(Actor a,String q,int n) { return fail("不能遍历档案"); }
      public List<Label> exact(Actor a,List<String> terms,int limit) {
        assertEquals(actor,a);
        assertTrue(terms.size() <= 512 && terms.stream().noneMatch(String::isBlank));
        batches.merge(kind,1,Integer::sum);
        return Arrays.stream(labels).filter(l -> kind.equals(l.reference().kind()) && terms.stream()
            .anyMatch(t -> t.equalsIgnoreCase(l.title()) || !kind.equals("PROJECT") && t.equalsIgnoreCase(l.detail()))).limit(limit).toList();
      }
      public Label describe(Actor a,String id) {
        assertEquals(actor,a);
        var ref = new Ref(kind,id);
        if (forbidden.contains(ref)) throw new AccessDenied();
        return Arrays.stream(labels).filter(l -> ref.equals(l.reference())).findFirst().orElseThrow(AgentConversations.Missing::new);
      }
      public Summary resolve(Actor a,String id) { return fail("发现实体不读正文"); }
      public void authorize(Actor a,String id) { describe(a,id); }
      public Summary primary(Actor a,String id) { return new Summary(describe(a,id),"测试档案"); }
    });
    return new ResourceContexts(providers, Clock.systemUTC());
  }

  private TurnIntent.Decision decision;
  private int inferences;
  private TurnPlanner desktop(Label... labels) {
    var interpreter = new TurnIntent.Interpreter() {
      public TurnIntent.Decision interpret(Actor actor,String prompt,TurnIntent.Context context) { return fail("普通桌面须经过协商入口"); }
      public TurnIntent.Decision interpret(Actor actor,String prompt,TurnIntent.Context context,TurnIntent.Exchange exchange) {
        inferences++;
        return decision;
      }
    };
    return new TurnPlanner(new PrepareTurn(null),interpreter,null,contexts(labels),null)
        .withDesktopInference(request -> fail("本用例的桌面解释器已提供计划，不应另行访问模型"));
  }

  @Test void companyQueriesAndAmbiguousEntityNamesBothUseTheDesktopInterpreter() {
    var project = label("PROJECT","p","星河中心","");
    var router = desktop(project);
    decision = new TurnIntent.Decision("employee.count","");
    assertEquals(DirectoryQuestion.Kind.COUNT, router.plan(actor,"公司有多少人？",List.of(),null,true).candidate().directory().kind());
    decision = new TurnIntent.Decision("employee.roster","");
    assertEquals(DirectoryQuestion.Kind.ROSTER, router.plan(actor,"公司有哪些员工？",List.of(),null,true).candidate().directory().kind());
    assertEquals(2,inferences);
    var prompt = "星河中心负责人是谁？";
    assertEquals(DirectoryQuestion.Kind.MANAGER,DirectoryQuestion.parse(prompt).kind());
    decision = new TurnIntent.Decision("resource.project","星河中心");
    var asProject = router.plan(actor,prompt,List.of(),null,true);
    assertEquals(List.of(project.reference()),asProject.references());
    decision = new TurnIntent.Decision("department.manager","星河中心");
    var asDepartment = router.plan(actor,prompt,List.of(),null,true);
    assertEquals(DirectoryQuestion.Kind.MANAGER,asDepartment.candidate().directory().kind());
    assertEquals(4,inferences);
  }

  @Test void desktopUsesTheProposedDomainAndAsksOnUnresolvedDuplicatesInThatDomain() {
    var homonym = label("CUSTOMER","c",bridge.title(),"C1");
    var twin = label("PROJECT","p2",bridge.title(),"");
    var router = desktop(bridge,twin,homonym);
    String prompt = "核对岚河巡检的登记情况";
    decision = new TurnIntent.Decision("resource.customer",bridge.title());
    assertEquals(List.of(homonym.reference()),router.plan(actor,prompt,List.of(),null,true).references());
    decision = new TurnIntent.Decision("resource.project",bridge.title());
    assertEquals(TurnIntent.Capability.CLARIFY,router.plan(actor,prompt,List.of(),null,true).capability());
    decision = new TurnIntent.Decision("conversation.general","");
    assertEquals(TurnPlanner.Mode.HARNESS,router.plan(actor,"岚河巡检这个名字听起来怎样",List.of(),null,true).mode());
    assertEquals(3,inferences);
  }

  @Test void crowdedHintsDeferToTheCapabilityWhileRevokedExplicitReferencesStillBlockPlanning() {
    for (int copies : List.of(9,34)) {
      var labels = new ArrayList<Label>();
      for (int i=0; i<copies; i++) labels.add(label("PROJECT","p"+i,"星河",""));
      var customer = label("CUSTOMER","c","星河","C-21");
      labels.add(customer);
      var router = desktop(labels.toArray(Label[]::new));
      decision = new TurnIntent.Decision("employee.identity","星河");
      assertEquals(DirectoryQuestion.person("星河"),router.plan(actor,"核对员工星河的身份",List.of(),null,true).candidate().directory());
      decision = new TurnIntent.Decision("resource.customer","星河");
      assertEquals(List.of(customer.reference()),router.plan(actor,"核对星河的登记情况",List.of(),null,true).references());
      decision = new TurnIntent.Decision("resource.project","星河");
      assertEquals(TurnIntent.Capability.CLARIFY,router.plan(actor,"核对星河的登记情况",List.of(),null,true).capability());
      int before = inferences;
      forbidden.add(customer.reference());
      assertEquals(TurnIntent.Failure.INVALID_CONTEXT,assertThrows(TurnIntent.Unavailable.class,
          () -> router.plan(actor,"核对员工星河的身份",List.of(customer.reference()),null,true)).reason());
      assertEquals(before,inferences);
      forbidden.clear();
    }
  }

  @Test void colloquialHandoverLocatesExactVisibleProjectWithoutAProjectKeyword() {
    var mentions = mentions(near,bridge);
    assertEquals(List.of(bridge), mentions.find(actor,"岚河巡检那边卡在哪道工序？给接班同事压成一句话",List.of()));
    assertEquals(Map.of("PROJECT",1,"CONTRACT",1,"CUSTOMER",1), batches);
    assertTrue(mentions.find(actor,"岚河那边卡在哪道工序？",List.of()).isEmpty());
  }
  @Test void writtenNamesBusinessNumbersAndOtherKindsWorkAcrossUnseenQuestions() {
    var mentions = mentions(client,contract,bridge);
    assertEquals(List.of(client), mentions.find(actor,"青桐智造，上次谈得怎么样？",List.of()));
    assertEquals(List.of(contract), mentions.find(actor,"帮我核对 ht-2027-x3 的签署日期。",List.of()));
    assertEquals(Set.of(client,contract), new HashSet<>(mentions.find(actor,"把《设备订购协议》跟「青桐智造」放在一起看",List.of())));
    assertTrue(mentions.find(actor,"你好，给我讲个笑话。",List.of()).isEmpty());
    assertTrue(mentions.find(actor,"您好！",List.of()).isEmpty());
    assertEquals(Map.of("PROJECT",3,"CONTRACT",3,"CUSTOMER",3), batches);
    assertEquals(List.of(bridge), mentions.find(actor,"你好，刚才说的是岚河巡检。",List.of()));
  }
  @Test void selectedReferenceDisambiguatesALabelButOtherMentionedResourcesRemainInScope() {
    var twin = label("PROJECT","second","岚河巡检","其他部门");
    var mentions = mentions(bridge,twin,client);
    String prompt = "岚河巡检这边如何？青桐智造现在情况呢？";
    assertEquals(Set.of(bridge,twin,client), new HashSet<>(mentions.find(actor,prompt,List.of())));
    assertEquals(Set.of(twin,client), new HashSet<>(mentions.find(actor,prompt,List.of(twin.reference()))));
  }
  @Test void aRevokedNameIsOmittedAndRevokedExplicitReferenceAsksForReselection() {
    var mentions = mentions(client);
    forbidden.add(client.reference());
    assertTrue(mentions.find(actor,"青桐智造最近有消息吗？", List.of()).isEmpty());
    assertThrows(TurnIntent.Clarify.class, () -> mentions.find(actor,"你看这家怎么样？",List.of(client.reference())));
  }
  @Test void moreExactResultsThanCanBePresentedCannotProduceASingleHint() {
    var labels = new Label[10];
    for (int i=0;i<labels.length;i++) labels[i]=label("PROJECT","p"+i,"园区更新","工程");
    var mentions = mentions(labels);
    assertThrows(TurnIntent.Clarify.class, () -> mentions.find(actor,"园区更新那边怎么样？",List.of()));
  }
  @Test void findsNamesAfterUnseenVerbsAndInsideShortClausesWithoutMatchingContainedNames() {
    var station = label("PROJECT","s","青篱迁站","工程");
    var inside = label("CUSTOMER","u","篱迁站","K1");
    var supplier = label("CUSTOMER","y","烟霞仪表","K2");
    var homonym = label("CONTRACT","h","青篱迁站","HT2");
    var mentions = mentions(station,inside,supplier,homonym);
    assertEquals(Set.of(station,homonym), new HashSet<>(mentions.find(actor,"有人催青篱迁站的事。它究竟绊在哪一步？我给对方回一句。",List.of())));
    assertEquals(List.of(supplier), mentions.find(actor,"下午碰到烟霞仪表代表。反馈怎么回？",List.of()));
    assertEquals(Set.of(station,homonym,inside), new HashSet<>(mentions.find(actor,"青篱迁站那边怎样？篱迁站也问了。",List.of())));
    assertTrue(mentions.find(actor,"午饭碰到两位校友。我想聊聊电影。",List.of()).isEmpty());
  }
  @Test void exactNameCanAppearAtEitherEdgeInAMiddleOrFinalSentence() {
    var name = label("PROJECT","sample","青篱迁站","实施");
    var mentions = mentions(name);
    for (var question : List.of("青篱迁站有人问过了", "主任突然提青篱迁站这个事", "有人问到青篱迁站",
        "要我回一句。说的是青篱迁站。", "资料核对过了吗？名字是青篱迁站。轮到谁去看？"))
      assertEquals(List.of(name), mentions.find(actor,question,List.of()), question);
  }
  @Test void overBudgetProseLeavesEntityExtractionToTheInterpreterAndKeepsExplicitQuotes() {
    var mentions = mentions(bridge);
    var prose = new StringBuilder();
    for (int n = 0; n < 60; n++) prose.appendCodePoint(0x4f00 + n);
    assertTrue(mentions.find(actor,prose + bridge.title(),List.of()).isEmpty());
    assertTrue(batches.isEmpty());
    assertEquals(List.of(bridge),mentions.find(actor,prose + "《岚河巡检》",List.of()));
  }
}
