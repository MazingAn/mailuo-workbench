package mailuo.workbench.ai.conversation.port.out;

import java.util.List;
import java.util.Optional;
import mailuo.workbench.ai.conversation.api.ConversationOrganization.*;

public interface ConversationOrganizationStore {
  Optional<Entry> find(String owner, Kind kind, String id);
  boolean save(String owner, Entry entry, long expected);
  List<Entry> list(String owner, int offset, int limit);
}
