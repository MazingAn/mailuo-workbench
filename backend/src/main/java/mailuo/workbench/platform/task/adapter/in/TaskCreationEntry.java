package mailuo.workbench.platform.task.adapter.in;

import mailuo.workbench.platform.directory.api.DirectoryQuery.Position;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.task.api.TaskCreation;
import mailuo.workbench.platform.workflow.api.SopInputHandler;
import mailuo.workbench.platform.workflow.api.WorkUnit.Contract;

@SopInputHandler.Entry
public final class TaskCreationEntry implements SopInputHandler.Json<TaskCreation> {
  @Override public Contract<TaskCreation> contract() { return TaskCreation.INPUT; }
  @Override public String requestKey(TaskCreation input) { return input.id(); }
  @Override public boolean usesBusinessIdentity() { return true; }
  @Override public boolean canRunDirect(Actor actor) { return true; }
  @Override public boolean canRunAt(Actor actor, Position position) { return true; }
}
