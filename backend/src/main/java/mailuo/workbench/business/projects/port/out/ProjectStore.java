package mailuo.workbench.business.projects.port.out;

import java.util.List;
import java.util.Optional;
import mailuo.workbench.business.projects.api.ProjectFile.Project;
import mailuo.workbench.business.projects.api.ProjectFile.ContractLink;
import mailuo.workbench.business.projects.api.ContractProjectAction.Choice;

public interface ProjectStore {
  Optional<Project> find(String id);
  boolean insert(Project project);
  boolean replace(Project project, long expectedVersion);
  List<Project> page(String organizationId, int offset, int limit);
  List<Project> namedAfter(List<String> names, String after, int limit);
  List<Project> ownedAfter(String ownerId, String after, int limit);
  List<Project> findAll(List<String> ids);
  List<Project> related(String customerId, String contractId, int offset, int limit);
  List<Project> potentialForContract(String customerId, String contractId, String afterId, int limit);

  record Confirmation(String key, Choice choice, ContractLink link) {}
  record Applied(Project project, Confirmation confirmation) {}
  Optional<Applied> confirmation(String key);
  /** Writes the project, link and uniquely keyed receipt as one operation. */
  boolean saveConfirmed(Project project, long expectedVersion, Confirmation confirmation);
}
