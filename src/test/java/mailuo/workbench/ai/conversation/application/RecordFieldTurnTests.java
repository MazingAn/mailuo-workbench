package mailuo.workbench.ai.conversation.application;

import static org.junit.jupiter.api.Assertions.*;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import mailuo.workbench.ai.conversation.api.RecordField;
import mailuo.workbench.ai.conversation.api.ResourceContext.*;
import mailuo.workbench.ai.conversation.port.out.ResourceProvider;
import mailuo.workbench.platform.identity.api.*;
import org.junit.jupiter.api.Test;

class RecordFieldTurnTests {
  private final Actor employee = new Actor("qa");
  private final Ref project = new Ref("PROJECT","bridge"), contract = new Ref("CONTRACT","order");
  private final Label projectLabel = new Label(project,"雾河接线","施工",List.of(),8);
  private final Label contractLabel = new Label(contract,"水槽供货协议","QA-770",List.of(),10);
  private String progress = "登记完成率为 40%。", unrelated = "无关资料";
  private boolean readable = true;
  private int interpreterCalls = 0;
  private final String due = "登记期限为试验后六日内。";

  private ResourceProvider source(Label record) {
    return new ResourceProvider() {
      public String kind() { return record.reference().kind(); }
      public List<Label> search(Actor a,String query,int limit) { return fail("不应遍历资源"); }
      public List<Label> exact(Actor a,List<String> terms,int limit) {
        return terms.contains(record.title()) ? List.of(record) : List.of();
      }
      public Label describe(Actor a,String id) {
        if (!record.reference().id().equals(id) || !readable || !a.equals(employee)) throw new AccessDenied();
        return record;
      }
      public Summary resolve(Actor a,String id) { return new Summary(describe(a,id),unrelated); }
      public void authorize(Actor a,String id) { describe(a,id); }
      public Optional<Summary> field(Actor a,String id,RecordField field) {
        var label = describe(a,id);
        if (field == RecordField.PROGRESS) return Optional.of(new Summary(label,progress));
        if (field != RecordField.PAYMENT) return Optional.empty();
        var clause = new Label(label.reference(),label.title(),"气密试验款",List.of(),1);
        return Optional.of(new Summary(clause,due));
      }
    };
  }
  private final ResourceContexts resources = new ResourceContexts(List.of(source(projectLabel),source(contractLabel)),Clock.systemUTC());
  private final Ref roster = new Ref(DirectoryQuestion.SOURCE,"count");
  private final FinalizeTurn verifier = new FinalizeTurn(null,null,(a,q) -> new Summary(new Label(roster,"通讯录","",List.of(),1),"当前可见六名在职员工。"),resources);
  private final TurnPlanner planner = new TurnPlanner(new PrepareTurn(null),(a,q,c) -> {
    interpreterCalls++;
    return new TurnIntent.Decision(q.contains("协议") || q.contains("试验款") ? "resource.contract" : "resource.project","");
  },(a,k,s) -> { throw new AssertionError("已绑定对象不必按名重查"); },resources,verifier);

  @Test void countAndProjectPercentAreVerifiedAsIndependentFieldsWithoutAskingTheClassifier() {
    var plan = planner.plan(employee,"公司有多少人，另外雾河接线现在完成了百分之多少？",List.of(),null,true);
    assertEquals(TurnIntent.Capability.BATCH,plan.capability());
    var answer = verifier.verify(employee,plan.candidate());
    assertTrue(answer.text().contains("六名") && answer.text().contains("40%"));
    assertEquals(List.of(roster,project),answer.references().subList(0,2));
    assertEquals("BUSINESS_EVIDENCE",answer.references().get(2).kind());
    assertEquals(0,interpreterCalls);
    assertFalse(answer.text().contains(unrelated));
  }

  @Test void oldProofRevalidatesPreciselyTheTypedValueAtPublishAndDuringHistoryReads() {
    var result = planner.plan(employee,"这个项目的完成百分比是多少？",List.of(project),null,true);
    var stamp = verifier.verify(employee,result.candidate()).references().getLast();
    assertEquals(progress,resources.resolve(employee,List.of(stamp)).resources().getFirst().text());
    unrelated = "别的字段刚更新";
    assertEquals(progress,verifier.verify(employee,result.candidate()).text());
    progress = "登记完成率为 60%。";
    assertThrows(IllegalStateException.class,() -> verifier.verify(employee,result.candidate()));
    assertTrue(resources.authorized(employee,List.of(stamp)).isEmpty());
    var fresh = planner.plan(employee,"项目进度百分比是多少？",List.of(project),null,true);
    readable = false;
    assertThrows(IllegalStateException.class,() -> verifier.verify(employee,fresh.candidate()));
    assertTrue(resources.resolve(employee,List.of(stamp)).resources().isEmpty());
  }

  @Test void relativeDeadlineUsesTheNamedPaymentWithoutAnInferenceAboutAcceptance() {
    String ask = "水槽供货协议原来约的那笔气密试验款，核验完还可以隔多久才付？";
    var plan = planner.plan(employee,ask,List.of(project),null,true);
    assertEquals(due,verifier.verify(employee,plan.candidate()).text());
    assertEquals(0,interpreterCalls);
    var other = planner.plan(employee,ask.replace("气密试验款","盐雾检测款"),List.of(),null,true);
    assertEquals(TurnPlanner.Mode.HYBRID,other.mode());
    var actual = planner.plan(employee,"水槽供货协议的气密试验款已经到账了吗？",List.of(),null,true);
    assertEquals(TurnPlanner.Mode.HYBRID,actual.mode());
  }

  @Test void preciseFieldPredicatesDoNotConsumeAdditionalOrUnknownTasks() {
    assertEquals(RecordField.BLOCKED_STEPS,RecordFieldQuestion.select("雾河接线目前卡在哪道工序？",projectLabel).orElseThrow().field());
    assertEquals(RecordField.BLOCKED_NOTES,RecordFieldQuestion.select("雾河接线卡在哪道工序，登记的原因是什么？",projectLabel).orElseThrow().field());
    assertEquals(RecordField.FINAL_PAYMENT,RecordFieldQuestion.select("QA-770 的尾款期限是什么？",contractLabel).orElseThrow().field());
    for (String prompt : List.of("雾河接线进度如何？","预测雾河接线下月完成了百分之多少？",
        "雾河接线完成率是多少，成本超了多少？","根据雾河接线的完成率写份说明","雾河接线的阻塞原因及对策是什么？"))
      assertTrue(RecordFieldQuestion.select(prompt,projectLabel).isEmpty(),prompt);
    assertTrue(RecordFieldQuestion.select("请判断水槽供货协议是否已验收并应当支付尾款",contractLabel).isEmpty());
    var wrongKind = new Ref("BUSINESS_EVIDENCE","f/pct/CONTRACT/"+"a#"+"A".repeat(43));
    assertTrue(resources.authorized(employee,List.of(wrongKind)).isEmpty());
  }
}
