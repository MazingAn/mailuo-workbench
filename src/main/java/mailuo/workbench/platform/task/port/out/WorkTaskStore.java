package mailuo.workbench.platform.task.port.out;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import mailuo.workbench.platform.task.api.ProjectWorkItems.Entry;
import mailuo.workbench.platform.task.api.ProjectWorkItems.Item;
import mailuo.workbench.platform.task.domain.WorkTask;

public interface WorkTaskStore {
  record Assignment(String id, String organizationId, String ownerId) {}

  List<Assignment> assignments(Set<String> ids);

  Optional<WorkTask> find(String id);

  WorkTask create(WorkTask requested);

  Item createProjectTask(WorkTask task, Item initial);

  Optional<Item> projectTask(String id);

  List<Item> projectTasks(String projectId);

  Item changeProjectTask(Item current, Entry entry);

  void saveChange(WorkTask next, long expectedVersion);

  List<WorkTask> ownedAtAnyTime(String personId);

  List<WorkTask> page(String ownerId, List<String> organizations, WorkTask.Status status, int offset, int limit);
}
