package mailuo.workbench.ai.conversation.application;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import mailuo.workbench.ai.conversation.domain.AgentConversation;
import mailuo.workbench.ai.conversation.domain.AgentConversation.Turn;
import mailuo.workbench.ai.conversation.port.out.AgentConversationStore;

public final class AgentConversations {
  private static final Pattern ID =
      Pattern.compile("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}");

  private final AgentConversationStore store;
  private final Clock clock;

  public AgentConversations(AgentConversationStore store, Clock clock) {
    this.store = store;
    this.clock = clock;
  }

  public List<AgentConversation> list(String ownerId) {
    return list(ownerId, false);
  }

  public List<AgentConversation> list(String ownerId, boolean generalOnly) {
    return store.list(ownerId, generalOnly);
  }

  public AgentConversation get(String ownerId, String id) {
    return store.find(ownerId, conversationId(id)).orElseThrow(Missing::new);
  }

  public AgentConversation create(String ownerId, String title) {
    var now = now();
    var conversation = new AgentConversation(
        UUID.randomUUID().toString(), title == null ? "新对话" : title(title), now, now, List.of());
    store.create(ownerId, conversation);
    return conversation;
  }

  public AgentConversation rename(String ownerId, String id, String title) {
    return store.rename(ownerId, conversationId(id), title(title), now()).orElseThrow(Missing::new);
  }

  public void delete(String ownerId, String id) {
    if (!store.delete(ownerId, conversationId(id))) throw new Missing();
  }

  public Turn append(
      String ownerId, String id, String turnId, String sopId, String prompt, String response,
      String modelId) {
    return append(ownerId,id,turnId,sopId,prompt,response,modelId,List.of());
  }
  public Turn append(String ownerId,String id,String turnId,String sopId,String prompt,String response,String modelId,
      List<mailuo.workbench.ai.conversation.api.ResourceContext.Ref> references) {
    String conversationId = conversationId(id);
    if (turnId == null || !ID.matcher(turnId).matches())
      throw new IllegalArgumentException("对话轮次编号无效");
    var refs=references==null?List.<mailuo.workbench.ai.conversation.api.ResourceContext.Ref>of():references.stream().distinct().toList();
    if(refs.size()>50||refs.stream().anyMatch(ref->ref==null||ref.kind()==null||ref.kind().length()>60||ref.id()==null||ref.id().length()>256))throw new IllegalArgumentException("对话引用无效");
    Turn requested = new Turn(
        turnId, optional(sopId, 256, "SOP 编号"), text(prompt, 16000, "输入内容"),
        text(response, 100000, "回答内容"), optional(modelId, 256, "模型编号"), now(),refs);
    var stored = store.append(ownerId, conversationId, requested).orElseThrow(Missing::new);
    if (!stored.sameContent(requested))
      throw new IllegalStateException("同一轮次编号已用于不同的对话内容");
    return stored;
  }

  public static final class Missing extends RuntimeException {}

  private Instant now() {
    return clock.instant().truncatedTo(ChronoUnit.MILLIS);
  }

  private static String conversationId(String id) {
    if (id == null || !ID.matcher(id).matches()) throw new Missing();
    return id;
  }

  private static String title(String value) {
    return text(value == null ? null : value.strip(), 120, "会话标题");
  }

  private static String optional(String value, int limit, String label) {
    return value == null || value.isBlank() ? null : text(value.strip(), limit, label);
  }

  private static String text(String value, int limit, String label) {
    if (value == null || value.isBlank() || value.length() > limit)
      throw new IllegalArgumentException(label + "须为 1 至 " + limit + " 个字符");
    return value;
  }
}
