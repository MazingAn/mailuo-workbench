package mailuo.workbench.business.projects.api;

import java.util.List;
import mailuo.workbench.platform.task.api.ProjectWorkItems.State;

/** 员工参与项目的协作摘要。成员身份仅授权读取此投影。 */
public final class MyProject {
  private MyProject() {}
  public enum Role { PROJECT_OWNER, STAGE_OWNER, TASK_OWNER }
  public record Stage(String title, ProjectExecution.StepState state) {}
  public record Task(String title, String ownerName, State state, boolean mine) {}
  public record Item(String id, String name, ProjectFile.Status status, List<Role> roles, Integer stagePercent,
                     String currentStage, List<Stage> myStages, List<Task> teamTasks, List<ProjectGovernance.AssignedTask> governanceTasks) {}
  public record Page(List<Item> items, String nextAfter) {}
}
