package mailuo.workbench.ai.conversation.application;

import java.util.List;
import java.util.regex.Pattern;
import mailuo.workbench.ai.conversation.api.ResourceContext.Ref;
import mailuo.workbench.ai.conversation.domain.AgentConversation.Turn;

/** The selected contract and the confirmed operation are separate conversational anchors. */
public final class ContractProjectRequest {
  private ContractProjectRequest() {}
  public static final String RECEIPT = "CONTRACT_PROJECT_OPERATION";
  private static final String LEAD = "(?:(?>那就|接着|现在|请|麻烦|帮我|替我|给我|一下|查查|查一下|看看|告诉我)[，,\\s]*+)*+";
  private static final String CONTRACT_POINTER = "(?:该|此|这份|这个|刚才的|刚才那份)";
  public static boolean pointerLiteral(String text) { return text!=null && text.matches(CONTRACT_POINTER+"合同"); }
  private static final Pattern LINK = Pattern.compile(LEAD
      + "(?:(?:把|为|给|将)?" + CONTRACT_POINTER + "?合同)?(?:关联|绑定|挂接)(?:到|上|一下)?(?:一个|对应的)?项目[吧。！!\\s]*");
  private static final Pattern PROGRESS = Pattern.compile(LEAD
      + "(?>刚刚|刚才|刚|已经|已|本次|这次|上次|关联|创建|新建|新|确认|对应|的|这个|那个|它的|它|该|这份|合同|项目|那|这|当前|现在|目前|执行|实际|，|,|\\s){0,32}+"
      + "(?:进度|进展|状态|阶段|做到|走到|到哪一步|进行到|完成了多少|怎么样了)"
      + "(?:怎么样|怎样|如何|是什么情况|是什么|是多少|到哪一步|哪一步|哪儿|哪|个|阶段|工序|节点|里程碑|一步|多少|了|呢|啊|什么|情况|[？?。！!\\s]){0,12}");
  static boolean direct(String question) { return LINK.matcher(question).matches(); }
  static boolean nonAction(String question) {
    return question.matches("(?s).*(?:不要|不必|别|不用|不需要|先不|解除|取消|解绑|介绍|教程|如何|怎么操作|怎么关联|假设|举例|是否关联|已经关联|关联了哪|关联的是|查一下关联|查询关联|查询对应|查看关联).*");
  }

  record Anchor(Ref receipt, Ref contract) {}
  static boolean readsProgress(String question) { return question.length() <= 160 && PROGRESS.matcher(question).matches(); }

  static Anchor progressAnchor(String conversationId, Turn previous, List<Ref> explicit) {
    if (previous == null) return null;
    if (!previous.parts().isEmpty()) {
      var candidates=previous.parts().stream().map(part->progressAnchor(conversationId,part,explicit))
          .filter(java.util.Objects::nonNull).distinct().toList();
      return candidates.size()==1 ? candidates.getFirst() : null;
    }
    var contracts = previous.references().stream().filter(ref -> "CONTRACT".equals(ref.kind())).distinct().toList();
    if (contracts.size() != 1 || explicit != null && !explicit.isEmpty() && !explicit.equals(contracts)) return null;
    Ref receipt;
    if (previous.actionDraft() != null && previous.actionDraft().kind().equals("CONTRACT_PROJECT"))
      receipt = new Ref(RECEIPT, conversationId + ":" + previous.id());
    else receipt = previous.references().stream().filter(ref -> RECEIPT.equals(ref.kind())).findFirst().orElse(null);
    return receipt == null ? null : new Anchor(receipt, contracts.getFirst());
  }
}
