package mailuo.workbench.ai.conversation.application;

import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import mailuo.workbench.ai.conversation.api.ResourceContext.Ref;
import mailuo.workbench.ai.conversation.domain.AgentConversation.Turn;
import mailuo.workbench.platform.identity.api.Actor;

/** Coordinates prepare and publish without sending the candidate to the client. */
public final class GeneralTurns {
  public enum Mode { HARNESS, PUBLISH }
  public record Plan(Mode mode, UUID turnId) {}
  private record Pending(String owner, String conversationId, String prompt, PrepareTurn.Candidate candidate,
                         Instant expiresAt) {}

  private final AgentConversations conversations;
  private final PrepareTurn prepareTurn;
  private final FinalizeTurn finalizeTurn;
  private final Clock clock;
  private final Map<UUID, Pending> pending = new HashMap<>();

  public GeneralTurns(AgentConversations conversations, PrepareTurn prepareTurn, FinalizeTurn finalizeTurn, Clock clock) {
    this.conversations = conversations;
    this.prepareTurn = prepareTurn;
    this.finalizeTurn = finalizeTurn;
    this.clock = clock;
  }

  public Plan prepare(Actor actor, String conversationId, String input, List<Ref> references) {
    if (input == null || input.isBlank() || input.length() > 16000)
      throw new IllegalArgumentException("请输入 1 至 16000 个字符");
    if (references != null && (references.size() > 8 || references.stream().anyMatch(GeneralTurns::invalid)))
      throw new IllegalArgumentException("对话引用无效");
    String prompt = input.strip();
    if (!prepareTurn.recognizes(prompt)) return new Plan(Mode.HARNESS, null);
    var item = conversations.get(actor.employeeId(), conversationId);
    if (item.turns().stream().anyMatch(turn -> turn.sopId() != null))
      throw new IllegalStateException("请从对应业务入口打开此对话");
    var candidate = prepareTurn.prepare(actor, prompt, references == null ? List.of() : references);
    var id = UUID.randomUUID();
    synchronized (pending) {
      var now = clock.instant();
      pending.values().removeIf(plan -> !plan.expiresAt().isAfter(now));
      if (pending.size() >= 512) throw new IllegalStateException("当前查询较多，请稍后重试");
      pending.put(id, new Pending(actor.employeeId(), conversationId, prompt, candidate, now.plusSeconds(120)));
    }
    return new Plan(Mode.PUBLISH, id);
  }

  public Turn publish(Actor actor, String conversationId, UUID turnId) {
    Pending plan;
    synchronized (pending) { plan = pending.get(turnId); }
    if (plan == null || !plan.expiresAt().isAfter(clock.instant()) || !plan.owner().equals(actor.employeeId())
        || !plan.conversationId().equals(conversationId))
      throw new IllegalStateException("本轮查询已不可用，请重新发送");
    return finalizeTurn.publish(actor, conversationId, turnId.toString(), plan.prompt(), plan.candidate());
  }

  private static boolean invalid(Ref ref) {
    return ref == null || ref.kind() == null || ref.id() == null || ref.id().isBlank() || ref.id().length() > 256;
  }
}
