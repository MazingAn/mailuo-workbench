package mailuo.workbench.ai.conversation.application;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import mailuo.workbench.ai.conversation.api.ResourceContext.*;
import mailuo.workbench.ai.conversation.domain.AgentConversation.Turn;
import mailuo.workbench.ai.conversation.port.out.ResourceProvider;
import mailuo.workbench.platform.identity.api.Actor;
import org.junit.jupiter.api.Test;

class TurnObjectBindingTests {
  final Actor actor = new Actor("employee");
  final Label old = label("PROJECT", "old", "松岗巡线", "市政");
  final Label fresh = label("PROJECT", "new", "榆河改线", "工程");
  final Label twin = label("PROJECT", "twin", "榆河改线", "工程");
  final Label contractA = label("CONTRACT", "a", "系统集成", "HT-201");
  final Label contractB = label("CONTRACT", "b", "系统集成", "HT-202");
  String capability = "resource.project", interpretedSubject="";

  private static Label label(String kind,String id,String title,String detail) {
    return new Label(new Ref(kind,id),title,detail,List.of(),1);
  }
  private TurnPlanner planner(Label... labels) {
    var sources = java.util.Arrays.stream(labels).map(l -> l.reference().kind()).distinct().map(kind -> (ResourceProvider)new ResourceProvider(){
      public String kind() {return kind;}
      public List<Label> search(Actor actor,String text,int limit){return fail("不得遍历全库");}
      public List<Label> exact(Actor actor,List<String> terms,int limit) {
        return java.util.Arrays.stream(labels).filter(l -> kind.equals(l.reference().kind()) && terms.stream().anyMatch(t ->
            t.equalsIgnoreCase(l.title()) || !kind.equals("PROJECT") && t.equalsIgnoreCase(l.detail()))).limit(limit).toList();
      }
      public Label describe(Actor actor,String id) {return java.util.Arrays.stream(labels).filter(l -> l.reference().equals(new Ref(kind,id))).findFirst().orElseThrow();}
      public Summary resolve(Actor actor,String id) {return new Summary(describe(actor,id), "本项目专属资料 "+id);}
    }).toList();
    var resources = new ResourceContexts(sources,Clock.systemUTC());
    return new TurnPlanner(new PrepareTurn(null),(actor,q,context) -> new TurnIntent.Decision(capability,interpretedSubject),
        (actor,k,name) -> { throw new TurnIntent.Clarify("请再次选择对象"); },resources,new FinalizeTurn(null,null,null,resources));
  }
  private Turn prior(Label label) {
    var proof = ResourceContexts.primaryEvidence(new Summary(label,"本项目专属资料 "+label.reference().id()));
    return new Turn("previous",null,"上一轮","答复",null,Instant.EPOCH,List.of(label.reference(),proof));
  }
  private void assertBound(Label target, TurnPlanner.Route route) {
    assertEquals(TurnPlanner.Mode.HYBRID,route.mode());
    assertEquals(List.of(target.reference()),route.references());
    var expected = ResourceContexts.primaryEvidence(new Summary(target,"本项目专属资料 "+target.reference().id()));
    assertEquals(List.of(expected),route.evidence(),"模型只能读取本轮所问对象");
  }
  @Test void currentNamedProjectReplacesUnmentionedExplicitSelection() {
    var planner = planner(old,fresh);
    assertBound(fresh,planner.plan(actor,"榆河改线现在卡在哪？",List.of(old.reference()),null,true));
    capability="conversation.general";
    assertBound(fresh,planner.plan(actor,"替我写一句榆河改线的交接情况",List.of(old.reference()),null,true));
  }
  @Test void previousProjectCannotStandInForAmbiguousCurrentNames() {
    var planner = planner(old,fresh,twin);
    var result = planner.plan(actor,"榆河改线现在卡在哪？",List.of(),prior(old),true);
    assertEquals(TurnPlanner.Mode.PUBLISH,result.mode());
    assertTrue(result.references().isEmpty() && result.evidence().isEmpty());
  }
  @Test void suppliedBusinessNumberWinsOverSelectedContractWithSameTitle() {
    capability="resource.contract";
    assertBound(contractB,planner(contractA,contractB).plan(actor,"系统集成 HT-202 的签署日期是什么？",
        List.of(contractA.reference()),null,true));
  }
  @Test void selectedMatchingTwinResolvesAmbiguityAndPlainFollowupCanUsePastObject() {
    var planner = planner(old,fresh,twin);
    assertBound(twin,planner.plan(actor,"榆河改线现在卡在哪？",List.of(twin.reference()),null,true));
    assertBound(old,planner.plan(actor,"它现在还差哪道工序？",List.of(),prior(old),true));
  }
  @Test void domainWordInScopedContractSceneDoesNotOverrideCurrentNamedContract() {
    capability="resource.contract";
    var subject = label("CONTRACT","other","维保协议","HT-555");
    var scoped = planner(contractA,subject).planScoped(actor,"维保协议约定的验收日期是什么？",List.of(contractA.reference()),"CONTRACT_FOLLOW_UP",List.of());
    assertEquals("CONTEXT",scoped.mode());
    assertEquals(subject.reference(),scoped.references().getFirst());
  }
  @Test void genericFieldMayContinueFromThePreviousRecordButAnUnknownNamedObjectCannot() {
    var planner = planner(old,fresh);
    for (String part : List.of("计划","计划上","这个环节","在计划上究竟叫什么")) {
      interpretedSubject = part;
      assertBound(fresh,planner.plan(actor,"那眼下卡着的这个环节，在计划上究竟叫什么？",List.of(),prior(fresh),true));
    }
    interpretedSubject = "计划";
    var unknown = planner.plan(actor,"柏塘隧检的这个计划目前还差什么？",List.of(),prior(fresh),true);
    assertEquals(TurnPlanner.Mode.PUBLISH,unknown.mode());
    assertTrue(unknown.evidence().isEmpty());
    interpretedSubject = "柏塘隧检";
    unknown = planner.plan(actor,"改查柏塘隧检，现在进度怎样？",List.of(old.reference()),prior(fresh),true);
    assertEquals(TurnPlanner.Mode.PUBLISH,unknown.mode());
    assertTrue(unknown.evidence().isEmpty());
    interpretedSubject = "";
    unknown = planner.plan(actor,"那个柏塘隧检项目现在进度怎样？",List.of(),prior(fresh),true);
    assertEquals(TurnPlanner.Mode.PUBLISH,unknown.mode());
    assertTrue(unknown.evidence().isEmpty());
    unknown = planner.plan(actor,"柏塘隧检进度怎样？",List.of(),prior(fresh),true);
    assertEquals(TurnPlanner.Mode.PUBLISH,unknown.mode());
    assertTrue(unknown.evidence().isEmpty());
  }
  @Test void aNamedContractUsesItsOwnClausesWhenTheModelMistakesPaymentTermsForProjectAmount() {
    var contract = label("CONTRACT","red","红松堆场排水核验合同","HT-777");
    capability="project.contract_amount";
    interpretedSubject=contract.title();
    assertBound(contract,planner(old,contract).plan(actor,"红松堆场排水核验合同当初约的那笔排水核验款，核验完还可以隔多久才付？",
        List.of(old.reference()),prior(old),true));
  }
}
