package mailuo.workbench.platform.task.api;

import java.util.List;

/** 仅供项目用例核对当前经办关系及展示团队任务摘要。 */
public interface ProjectTaskAssignments {
  record Row(String projectId, String title, String ownerId, ProjectWorkItems.State state) {}

  List<String> assignedProjectsAfter(String employeeId, String after, int limit);
  List<Row> teamTasks(List<String> projectIds);
  boolean assignedTo(String projectId, String employeeId);
}
