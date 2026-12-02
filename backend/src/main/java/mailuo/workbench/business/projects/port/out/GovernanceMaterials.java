package mailuo.workbench.business.projects.port.out;

import java.util.Set;
import mailuo.workbench.platform.identity.api.Actor;

public interface GovernanceMaterials {
  Set<String> visible(Actor actor, String projectId, Set<String> requested);
}
