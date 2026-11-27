package mailuo.workbench.business.projects.port.out;

import java.util.List;
import java.util.Optional;
import mailuo.workbench.business.projects.api.ProjectFile.Project;

public interface ProjectStore {
  Optional<Project> find(String id);
  boolean insert(Project project);
  boolean replace(Project project, long expectedVersion);
  List<Project> page(String organizationId, int offset, int limit);
  List<Project> related(String customerId, String contractId, int offset, int limit);
}
