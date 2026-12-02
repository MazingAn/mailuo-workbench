package mailuo.workbench.business.workrecords.port.out;

import mailuo.workbench.platform.identity.api.Actor;

public interface WorkRecordProjects {
  boolean participates(Actor actor, String projectId);
}
