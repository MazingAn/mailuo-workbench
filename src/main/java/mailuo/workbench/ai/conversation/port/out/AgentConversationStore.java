package mailuo.workbench.ai.conversation.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import mailuo.workbench.ai.conversation.domain.AgentConversation;
import mailuo.workbench.ai.conversation.domain.AgentConversation.Turn;

public interface AgentConversationStore {
  List<AgentConversation> list(String ownerId, boolean generalOnly);

  Optional<AgentConversation> find(String ownerId, String id);

  void create(String ownerId, AgentConversation conversation);

  Optional<AgentConversation> rename(String ownerId, String id, String title, Instant updatedAt);

  boolean delete(String ownerId, String id);

  /** Atomically append by turn ID, or return the already stored turn on replay. */
  Optional<Turn> append(String ownerId, String id, Turn turn);

  final class ConversationFull extends RuntimeException {
    public ConversationFull(Throwable cause) {
      super(cause);
    }
  }
}
