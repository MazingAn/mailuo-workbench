package mailuo.workbench.business.projects.port.out;

import java.time.Instant;
import java.util.List;
import mailuo.workbench.business.projects.api.ProjectGovernance.Edit;

public interface GovernanceJournal {
  record Revision(String projectId, String itemId, Edit edit, String actorId, Instant at) {
    public long version() { return edit.version() + 1; }
  }
  List<Revision> list(String projectId);
  List<Revision> history(String projectId, String itemId);
  List<String> ownerProjectsAfter(String employeeId, String after, int limit);
  boolean append(Revision revision);
}
