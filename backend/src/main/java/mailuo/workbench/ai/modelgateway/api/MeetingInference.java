package mailuo.workbench.ai.modelgateway.api;

import mailuo.workbench.platform.identity.api.Actor;

/** 仅供服务端会议用例调用，访问具体会议和成员身份由会议用例核验。 */
@FunctionalInterface
public interface MeetingInference {
  enum Operation { AGENDA, INSIGHTS, MINUTES }
  String extractMeeting(Actor actor, Operation operation, String system, String input);
}
