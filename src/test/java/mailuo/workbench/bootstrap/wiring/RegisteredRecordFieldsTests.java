package mailuo.workbench.bootstrap.wiring;

import static org.junit.jupiter.api.Assertions.*;
import static mailuo.workbench.ai.conversation.api.RecordField.*;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import mailuo.workbench.business.contracts.api.ContractIntake.*;
import mailuo.workbench.business.projects.api.ProjectExecution.*;
import org.junit.jupiter.api.Test;

class RegisteredRecordFieldsTests {
  private static Step step(String title, StepState state, String note) {
    return new Step(title,title,"模板文字",state,null,null,null,"佐证不是说明",note);
  }
  private static View view(Step... steps) {
    var plan = new Plan("p",17,false,List.of(steps),"qa", Instant.EPOCH);
    return new View(plan,"BLOCKED",33,"非阻塞的第一阶段",false,Map.of());
  }
  private static Details details(Clause... clauses) {
    return new Details("内部摘要",List.of(),List.of(clauses),"交付安排","qa");
  }

  @Test void projectFieldsUseTheExecutionProjectionAndEveryCurrentlyBlockedStep() {
    var plan = view(step("初验",StepState.DONE,"过去的阻塞"),step("辅材",StepState.BLOCKED,"等待检验报告"),
        step("冷却",StepState.BLOCKED,null),step("收尾",StepState.IN_PROGRESS,"未确认原因"));
    assertEquals("「联调」登记完成率为 33%。",RegisteredRecordFields.project("p","联调",plan,PROGRESS).orElseThrow().text());
    assertEquals("「联调」当前阻塞工序为辅材、冷却。",RegisteredRecordFields.project("p","联调",plan,BLOCKED_STEPS).orElseThrow().text());
    assertEquals("「联调」当前阻塞工序及登记说明\n辅材：等待检验报告\n冷却：未登记说明",
        RegisteredRecordFields.project("p","联调",plan,BLOCKED_NOTES).orElseThrow().text());
    assertTrue(RegisteredRecordFields.project("p","联调",view(step("初验",StepState.IN_PROGRESS,"历史受阻")),
        BLOCKED_NOTES).orElseThrow().text().contains("没有标记为阻塞"));
  }

  @Test void contractAnswersCiteTheLiteralAgreementAndPublishNoActualEvent() {
    var source = details(new Clause("防水测试款","测试合格后七个工作日内","P3","2026-02-01","2026-02-05","登记凭证"));
    var value = RegisteredRecordFields.contract("c","供货协议",source,PAYMENT).orElseThrow();
    assertEquals("「供货协议」登记付款条款为“防水测试款”，登记期限为“测试合格后七个工作日内”。",value.text());
    assertEquals("防水测试款",value.label().detail());
    assertTrue(RegisteredRecordFields.contract("c","供货协议",null,PAYMENT).isEmpty());
    assertTrue(RegisteredRecordFields.contract("c","供货协议",details(),PAYMENT).isEmpty());
  }

  @Test void multiplePaymentRowsRequireAnUnambiguousRequestedPhase() {
    var first = new Clause("首付款","签约后十日内",null);
    var last = new Clause("尾款","终验后五日内",null);
    var rows = details(first,last);
    assertTrue(RegisteredRecordFields.contract("c","协议",rows,PAYMENT).isEmpty());
    assertTrue(RegisteredRecordFields.contract("c","协议",rows,FIRST_PAYMENT).orElseThrow().text().contains("签约后十日内"));
    assertTrue(RegisteredRecordFields.contract("c","协议",rows,FINAL_PAYMENT).orElseThrow().text().contains("终验后五日内"));
    assertTrue(RegisteredRecordFields.contract("c","协议",rows,ADVANCE_PAYMENT).isEmpty());
    assertTrue(RegisteredRecordFields.contract("c","协议",details(first,last,last),FINAL_PAYMENT).isEmpty());
    var compound = new Clause("分三期付清，尾款统一结算",null,null);
    assertTrue(RegisteredRecordFields.contract("c","协议",details(compound),FINAL_PAYMENT).isEmpty());
  }
}
