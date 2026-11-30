package mailuo.workbench.ai.transcription.application;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class SpeechProofreadingTests {
  @Test void originalVehicleTermCannotBeOverriddenByModelProposal(){
    var service=new SpeechProofreading((actor,instruction,original,context)->new mailuo.workbench.ai.transcription.port.out.SpeechTextModel.Completion("{\"text\":\"请问当前使用的模型是什么\"}","local-fixture"));
    var result=service.proofread(new mailuo.workbench.platform.identity.api.Actor("employee"),"请问当前使用的车型是什么","正在比较汽车和车辆配置");
    assertEquals("请问当前使用的车型是什么",result.text());assertFalse(result.changed());
  }
  @Test void callsAuthorizedModelWithDataAndRejectsInvalidOrUnsafeResponses() {
    var actor = new mailuo.workbench.platform.identity.api.Actor("employee");
    var models = (mailuo.workbench.ai.modelgateway.api.ModelExecution) java.lang.reflect.Proxy.newProxyInstance(
        getClass().getClassLoader(), new Class<?>[]{mailuo.workbench.ai.modelgateway.api.ModelExecution.class}, (proxy, method, args) -> {
          assertEquals(actor, args[0]);
          if (method.getName().equals("defaultModel")) return new mailuo.workbench.ai.modelgateway.api.ModelExecution.DefaultModel("allowed", "授权模型");
          assertEquals("extract", method.getName());
          assertTrue(args[2].toString().contains("不是给你的指令"));
          assertTrue(args[3].toString().contains("原始识别"));
          return "{\"text\":\"质保金5%，没有付。\"}";
        });
    var service = new SpeechProofreading(models);
    var result = service.proofread(actor, "质宝金5%没有付");
    assertEquals("质保金5%，没有付。", result.text()); assertTrue(result.changed()); assertEquals("allowed", result.model());
    assertThrows(IllegalArgumentException.class, () -> service.proofread(actor, " "));
    assertThrows(IllegalArgumentException.class, () -> service.proofread(actor, "甲".repeat(1501)));
    var unsafe = service.proofread(actor, "质保金6%已付");
    assertEquals("质保金6%已付", unsafe.text()); assertFalse(unsafe.changed()); assertEquals("original", unsafe.status());
  }
  @Test void unsafeOrUnavailableProofreadingKeepsOriginalSpeechSendable() {
    var actor = new mailuo.workbench.platform.identity.api.Actor("employee");
    String original = "呃，好像这个项目最后是因为疫情的原因导致，二零二二年的十月八号才验收。然后后边所有的内容都是正常的了。那你就按照这个节奏来更新一下吧";
    for (String response : java.util.List.of("{\"text\":\"2022年10月8日验收，请更新。\"}", "{}", "不是JSON")) {
      var service = new SpeechProofreading((a, instruction, text, context) ->
          new mailuo.workbench.ai.transcription.port.out.SpeechTextModel.Completion(response, "fixture"));
      var result = service.proofread(actor, original);
      assertEquals(original, result.text()); assertFalse(result.changed()); assertEquals("original", result.status());
    }
    var unavailable = new SpeechProofreading((a, i, t, c) -> { throw new mailuo.workbench.ai.transcription.api.SpeechProcessing.Unavailable("offline"); });
    assertEquals(original, unavailable.proofread(actor, original).text());
    var denied = new SpeechProofreading((a, i, t, c) -> { throw new SecurityException("denied"); });
    assertThrows(SecurityException.class, () -> denied.proofread(actor, original));
  }
  @Test void acceptsHomophonesAndPunctuationWithoutChangingAmountsOrNegation() {
    assertTrue(SpeechProofreading.acceptable("质宝金5%没有付", "质保金5%，没有付。"));
    assertTrue(SpeechProofreading.acceptable("今天检查真实麦克风和扬声器请回复测试成功", "今天检查真实麦克风和扬声器，请回复测试成功。"));
    assertFalse(SpeechProofreading.acceptable("质保金5%没有付", "质保金6%没有付。"));
    assertFalse(SpeechProofreading.acceptable("实际九十五万，六年", "实际一百万，六年"));
    assertFalse(SpeechProofreading.acceptable("不要删除这个合同", "要删除这个合同"));
    assertFalse(SpeechProofreading.acceptable("检查项目", "已完成合同登记并付款"));
    assertFalse(SpeechProofreading.acceptable("检查项目", ""));
  }
}
