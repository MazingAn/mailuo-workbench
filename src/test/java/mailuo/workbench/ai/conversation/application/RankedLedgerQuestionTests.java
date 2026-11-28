package mailuo.workbench.ai.conversation.application;

import static org.junit.jupiter.api.Assertions.*;
import java.time.Clock;
import java.util.List;
import mailuo.workbench.ai.conversation.api.ResourceContext.*;
import mailuo.workbench.ai.conversation.port.out.ResourceProvider;
import mailuo.workbench.platform.identity.api.Actor;
import org.junit.jupiter.api.Test;

class RankedLedgerQuestionTests {
  private static ResourceProvider ledger(RankedLedgerQuestion query, String answer) {
    return new ResourceProvider() {
      public String kind() { return query.source.kind(); }
      public List<Label> search(Actor actor, String term, int limit) { return List.of(); }
      public Summary resolve(Actor actor, String id) {
        assertEquals(query.source.id(),id);
        return new Summary(new Label(query.source,query.title,"台账",List.of(),1),answer);
      }
    };
  }
  private final Actor employee = new Actor("test");
  private final ResourceContexts sources = new ResourceContexts(List.of(
      ledger(RankedLedgerQuestion.PROJECT,"项目甲最近推进，关联金额100元。"),
      ledger(RankedLedgerQuestion.CONTRACT,"合同乙金额800元，对方为客户丙。")),Clock.systemUTC());
  private final FinalizeTurn verifier = new FinalizeTurn(null,null,null,sources);
  private TurnPlanner planner(TurnIntent.Interpreter interpreter) {
    return new TurnPlanner(new PrepareTurn(null),interpreter,null,sources,verifier);
  }
  private static final String project = "最近执行的工程叫什么，合同价多少";
  private static final String contract = "全公司金额最高的合同是哪份，签约客户是谁";
  private static TurnIntent.Step step(String clause, RankedLedgerQuestion tool) {
    return new TurnIntent.Step(clause,tool.capability.id(),"");
  }
  private static TurnIntent.Decision batch(TurnIntent.Step... steps) {
    return new TurnIntent.Decision("facts.batch","",List.of(steps));
  }

  @Test void modelReceivesWholeUtteranceOnceAndItsStepOrderGovernsBothReads() {
    for (boolean projectFirst : List.of(true,false)) {
      var query = projectFirst ? project+"？"+contract+"？" : contract+"。还有，"+project+"？";
      var count = new java.util.concurrent.atomic.AtomicInteger();
      var router = planner((actor,utterance,context) -> {
        assertEquals(query,utterance);
        count.incrementAndGet();
        var a = step(project,RankedLedgerQuestion.PROJECT);
        var b = step(contract,RankedLedgerQuestion.CONTRACT);
        return projectFirst ? batch(a,b) : batch(b,a);
      });
      var plan = router.plan(employee,query,List.of(),null,true);
      assertEquals(1,count.get());
      assertEquals(TurnPlanner.Strategy.HYBRID,plan.strategy());
      var answer = verifier.verify(employee,plan.candidate());
      assertEquals(2,answer.references().size());
      assertEquals(projectFirst,answer.text().indexOf("项目甲")<answer.text().indexOf("合同乙"));
    }
  }

  @Test void rejectedAndUnavailableModelPlansCannotPublishAReadyMadePairOfAnswers() {
    String question = project + "？" + contract;
    var offline = planner((actor,prompt,context)->{throw new TurnIntent.Unavailable();});
    assertThrows(TurnIntent.Unavailable.class,()->offline.plan(employee,question,List.of(),null,true));
    var missing = planner((actor,prompt,context)->batch(step("合同价多少",RankedLedgerQuestion.PROJECT),
        step(contract,RankedLedgerQuestion.CONTRACT)));
    assertTrue(verifier.verify(employee,missing.plan(employee,question,List.of(),null,true).candidate()).references().isEmpty());
    var declined = planner((actor,prompt,context)->batch(new TurnIntent.Step(project,"conversation.unsupported",""),
        step(contract,RankedLedgerQuestion.CONTRACT)));
    var answer = verifier.verify(employee,declined.plan(employee,question,List.of(),null,true).candidate());
    assertEquals(1,answer.references().size());
    assertFalse(answer.text().contains("100元"));
    assertTrue(answer.text().contains("800元"));
  }

  @Test void aSigningPeriodCannotBeTakenFromAnAcceptanceOrPaymentDate() {
    assertEquals("2024-08",ContractRegisterQuestion.rankingPeriod("2024年8月签署的合同中价款最高的是哪一份"));
    assertTrue(ContractRegisterQuestion.supportedRankingCondition("从2024年8月签署的合同里按价款排","2024年8月签署"));
    assertFalse(RankedLedgerQuestion.CONTRACT.fitsScope("2024年8月验收的合同中价款最高的是哪一份"));
    assertFalse(RankedLedgerQuestion.CONTRACT.fitsScope("2024年8月之前签订的合同里最高的是哪份"));
    assertFalse(RankedLedgerQuestion.CONTRACT.fitsScope("北河分公司2024年8月签订的合同里最高的是哪份"));
  }

  @Test void aDatedModelStepReadsTheDatedEvidenceInsteadOfTheUnfilteredRanking() {
    String dated = "2024年8月签署的合同里总价最高的是哪份";
    var periodLedger = new ResourceProvider() {
      public String kind() { return RankedLedgerQuestion.CONTRACT.source.kind(); }
      public List<Label> search(Actor actor,String term,int limit) { return List.of(); }
      public Summary resolve(Actor actor,String id) {
        assertEquals("maximum/2024-08",id);
        return new Summary(new Label(new Ref(kind(),id),"指定期间","台账",List.of(),1),"签订期间内登记了合同丁。");
      }
    };
    var refs = new ResourceContexts(List.of(periodLedger,ledger(RankedLedgerQuestion.PROJECT,"项目甲。")),Clock.systemUTC());
    var finalizer = new FinalizeTurn(null,null,null,refs);
    var router = new TurnPlanner(new PrepareTurn(null),(actor,query,context) ->
        batch(step(dated,RankedLedgerQuestion.CONTRACT),step(project,RankedLedgerQuestion.PROJECT)),null,refs,finalizer);
    var answer = finalizer.verify(employee,router.plan(employee,dated+"？"+project,List.of(),null,true).candidate());
    assertTrue(answer.text().contains("合同丁"));
    assertTrue(answer.references().getFirst().id().contains("maximum/2024-08#"));
  }

  @Test void aReportingAudienceDoesNotBecomeACustomerOrEraseARealFilter() {
    var result = ContractRegisterQuestion.interpreted("我们要向财务部汇报一下，我们最近签订的合同叫什么、金额多少？只报这两个字段即可。",null);
    assertNotNull(result);
    assertTrue(result.price());
    assertNull(ContractRegisterQuestion.interpreted("我们要向财务部汇报一下，北河项目最近签订的合同叫什么、金额多少？",null));
    assertNull(ContractRegisterQuestion.interpreted("我准备给客户说一声，去年签订的合同中最近那一份金额多少？",null));
    assertNull(ContractRegisterQuestion.interpreted("我准备给客户说一声，给青石集团最近签署的合同价款多少？",null));
  }

  @Test void unsupportedFiltersAndLossOfAccessAreCheckedIndependentlyForEachModelStep() {
    var scoped = "去年" + project;
    var router = planner((a,p,c) -> batch(step(scoped,RankedLedgerQuestion.PROJECT),step(contract,RankedLedgerQuestion.CONTRACT)));
    var result = verifier.verify(employee,router.plan(employee,scoped+"？"+contract,List.of(),null,true).candidate());
    assertEquals(1,result.references().size());
    assertFalse(result.text().contains("100元"));
    assertTrue(result.text().contains("800元"));
    assertFalse(RankedLedgerQuestion.CONTRACT.fitsScope("北河分公司金额最大的合同是哪份"));
    var valid = planner((a,p,c) -> batch(step(project,RankedLedgerQuestion.PROJECT),step(contract,RankedLedgerQuestion.CONTRACT)));
    var plan = valid.plan(employee,project+"？"+contract,List.of(),null,true);
    var remaining = new ResourceContexts(List.of(ledger(RankedLedgerQuestion.CONTRACT,"合同乙金额800元，对方为客户丙。")),Clock.systemUTC());
    var current = new FinalizeTurn(null,null,null,remaining).verify(employee,plan.candidate());
    assertEquals(1,current.references().size());
    assertTrue(current.text().contains("已变化") && current.text().contains("800元"));
  }
}
