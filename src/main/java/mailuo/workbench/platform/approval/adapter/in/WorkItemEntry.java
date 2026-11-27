package mailuo.workbench.platform.approval.adapter.in;

import mailuo.workbench.platform.approval.api.WorkItem;
import mailuo.workbench.platform.directory.api.DirectoryQuery.Position;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.ResourceAccess;
import mailuo.workbench.platform.workflow.api.SopInputHandler;
import mailuo.workbench.platform.workflow.api.WorkUnit.Contract;

@SopInputHandler.Entry
public record WorkItemEntry(ResourceAccess access) implements SopInputHandler.Json<WorkItem> {
  @Override public Contract<WorkItem> contract() { return WorkItem.INPUT; }
  @Override public String requestKey(WorkItem input) { return input.requestKey(); }
  @Override public boolean canRunDirect(Actor actor) { return access.permits(actor, "sops.manage", null, null); }
  @Override public boolean canRunAt(Actor actor, Position position) { return true; }
}
