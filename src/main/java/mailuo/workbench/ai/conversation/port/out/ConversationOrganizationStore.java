package mailuo.workbench.ai.conversation.port.out;

import java.util.List;
import java.util.Optional;
import mailuo.workbench.ai.conversation.api.ConversationOrganization.*;

public interface ConversationOrganizationStore {
  record Stored(Entry entry, boolean includesDraft) {}
  Optional<Stored> find(String owner, Kind kind, String id);
  boolean save(String owner, Stored value, long expected);
  List<Stored> list(String owner, int offset, int limit);
}
