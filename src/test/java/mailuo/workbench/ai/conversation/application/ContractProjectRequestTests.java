package mailuo.workbench.ai.conversation.application;

import static org.junit.jupiter.api.Assertions.*;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import mailuo.workbench.ai.conversation.api.ResourceContext.Ref;
import mailuo.workbench.ai.conversation.domain.ActionDraft;
import mailuo.workbench.ai.conversation.domain.AgentConversation.Turn;
import org.junit.jupiter.api.Test;

class ContractProjectRequestTests {
  private final Ref contract = new Ref("CONTRACT", "qa-contract");
  private final ActionDraft draft = new ActionDraft(ActionDraft.CONTRACT_PROJECT,
      Map.of("contractId", contract.id(), "contractTitle", "样本合同"));
  private final Turn pending = new Turn("turn", null, "帮我关联项目", "请核对", null,
      Instant.EPOCH, List.of(contract), draft);

  @Test void readsBindToSavedConfirmationEvenIfItsContractRemainsSelected() {
    var anchor = ContractProjectRequest.progressAnchor("conversation", pending, List.of(contract));
    assertEquals(new Ref(ContractProjectRequest.RECEIPT, "conversation:turn"), anchor.receipt());
    var answer = new Turn("answer", null, "项目进度如何", "核对结果", null,
        Instant.EPOCH, List.of(contract, anchor.receipt(), new Ref("BUSINESS_EVIDENCE", "snapshot")));
    assertEquals(anchor, ContractProjectRequest.progressAnchor("conversation", answer, List.of()));
    assertNull(ContractProjectRequest.progressAnchor("conversation", answer, List.of(new Ref("PROJECT", "another"))));
    assertNull(ContractProjectRequest.progressAnchor("conversation", answer, List.of(new Ref("CONTRACT", "another"))));
    assertThrows(IllegalArgumentException.class, () -> draft.checkSources(List.of(new Ref("CONTRACT", "another"))));
  }

  @Test void onlyClearRequestsStartAFormOrReadTheCurrentProjectsProgressLocally() {
    for (var question : List.of("帮我关联项目", "请把这份合同关联到一个项目", "给该合同挂接项目"))
      assertTrue(ContractProjectRequest.direct(question), question);
    for (var question : List.of("请把这份合同解除关联", "我想了解怎么关联项目", "不要帮我关联项目", "这份合同关联的是哪个项目？"))
      assertFalse(ContractProjectRequest.direct(question), question);
    for (var question : List.of("刚才关联的项目目前做到哪个阶段了？", "这个项目现在进度如何？", "项目进度"))
      assertTrue(ContractProjectRequest.readsProgress(question), question);
    for (var question : List.of("别查进度", "把项目进度改成50%", "那个北岸项目进度如何？", "项目进度和成本怎么样？"))
      assertFalse(ContractProjectRequest.readsProgress(question), question);
  }
}
