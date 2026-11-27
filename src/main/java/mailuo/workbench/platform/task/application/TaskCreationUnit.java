package mailuo.workbench.platform.task.application;

import java.util.List;
import mailuo.workbench.platform.task.api.TaskCreation;
import mailuo.workbench.platform.task.domain.WorkTask;
import mailuo.workbench.platform.workflow.api.SopDefinition;
import mailuo.workbench.platform.workflow.api.WorkUnit;

public final class TaskCreationUnit {
  private static final SopDefinition.Step CREATE = new SopDefinition.Step("task.create", 1);
  private static final WorkUnit.Contract<WorkTask> TASK = new WorkUnit.Contract<>("work-task.v1", WorkTask.class);

  private TaskCreationUnit() {}

  public static WorkUnit<TaskCreation, WorkTask> create(WorkTasks tasks) {
    return WorkUnit.recoverable(CREATE.unitId(), CREATE.version(), "创建工作任务", TaskCreation.INPUT, TASK,
        (context, input) -> tasks.create(context.actor(), input.id(), input.title(), input.sopId(),
            input.ownerId(), input.organizationId()).creationReceipt(),
        (context, input) -> tasks.readCreation(context.actor(), input.id(), input.title(), input.sopId(),
            input.ownerId(), input.organizationId()).creationReceipt());
  }

  public static SopDefinition example() {
    return new SopDefinition("work-task-create", 1, "创建工作任务", List.of(CREATE));
  }
}
