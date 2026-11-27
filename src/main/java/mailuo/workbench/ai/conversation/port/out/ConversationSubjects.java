package mailuo.workbench.ai.conversation.port.out;

import mailuo.workbench.ai.conversation.api.ConversationOrganization.*;
import mailuo.workbench.platform.identity.api.Actor;

/** 整理只能作用于员工自己的对话标识，不读取受限的合同正文。 */
public interface ConversationSubjects {
  void requireAvailable(Actor actor, Kind kind, String id);
  Subject describeFollowUp(Actor actor, String contractId);
  void requireProject(Actor actor, String projectId);
  java.util.List<Subject> owned(Actor actor);
}
