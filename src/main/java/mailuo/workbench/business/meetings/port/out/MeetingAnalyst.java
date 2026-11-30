package mailuo.workbench.business.meetings.port.out;

import java.util.List;
import mailuo.workbench.business.meetings.api.MeetingFile.*;
import mailuo.workbench.business.meetings.domain.MeetingRecord;
import mailuo.workbench.platform.identity.api.Actor;

public interface MeetingAnalyst {
  List<String> agenda(Actor actor, String topic, List<Material> materials);
  Insights insights(Actor actor, MeetingRecord meeting);
  Minutes minutes(Actor actor, MeetingRecord meeting);
  final class Unavailable extends RuntimeException {
    public Unavailable(String message, Throwable cause) { super(message, cause); }
  }
}
