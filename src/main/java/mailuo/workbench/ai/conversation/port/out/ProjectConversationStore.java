package mailuo.workbench.ai.conversation.port.out;
import java.util.List;
import mailuo.workbench.ai.conversation.api.ResourceContext.SharedNote;
public interface ProjectConversationStore {
  void append(SharedNote note);
  List<SharedNote> recent(String projectId,int limit);
}
