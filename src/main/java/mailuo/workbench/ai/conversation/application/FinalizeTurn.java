package mailuo.workbench.ai.conversation.application;

import java.util.List;
import mailuo.workbench.ai.conversation.application.PrepareTurn.Candidate;
import mailuo.workbench.ai.conversation.application.PrepareTurn.ContractAmounts;
import mailuo.workbench.ai.conversation.domain.AgentConversation.Turn;
import mailuo.workbench.platform.identity.api.Actor;

/** Rechecks the facts and saves exactly the answer that will be published. */
public final class FinalizeTurn {
  private final ContractAmounts amounts;
  private final AgentConversations conversations;

  public FinalizeTurn(ContractAmounts amounts, AgentConversations conversations) {
    this.amounts = amounts;
    this.conversations = conversations;
  }

  public Turn publish(Actor actor, String conversationId, String turnId, String prompt, Candidate candidate) {
    var expected = candidate.amount();
    if (expected == null)
      return conversations.append(actor.employeeId(), conversationId, turnId, null, prompt, candidate.text(), null);

    var current = amounts.read(actor, expected.projectId(), candidate.explicitContract() ? expected.contractId() : null);
    if (!expected.equals(current)) throw new IllegalStateException("合同依据已变化，请重新查询。");
    String response = "「%s」的合同登记金额为 %s %s。\n\n合同编号 %s，登记版本 %d。金额依据见本轮引用来源。"
        .formatted(current.projectName(), current.amount(), current.currency(), current.contractNumber(), current.revision());
    return conversations.append(actor.employeeId(), conversationId, turnId, null, prompt, response, null,
        List.of(current.reference()));
  }
}
