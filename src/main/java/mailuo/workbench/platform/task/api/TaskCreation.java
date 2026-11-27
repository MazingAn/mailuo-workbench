package mailuo.workbench.platform.task.api;

import mailuo.workbench.platform.workflow.api.WorkUnit;

public record TaskCreation(String id, String title, String sopId, String ownerId, String organizationId) {
  public static final WorkUnit.Contract<TaskCreation> INPUT = new WorkUnit.Contract<>("task-create.v1", TaskCreation.class);
}
