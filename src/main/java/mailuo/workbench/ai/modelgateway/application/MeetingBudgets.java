package mailuo.workbench.ai.modelgateway.application;

import java.util.UUID;
import mailuo.workbench.ai.modelgateway.api.MeetingBudget.*;
import mailuo.workbench.ai.modelgateway.port.out.MeetingBudgetStore;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.ResourceAccess;

public final class MeetingBudgets {
  private final MeetingBudgetStore store;
  private final ResourceAccess access;
  public MeetingBudgets(MeetingBudgetStore store, ResourceAccess access) {
    this.store = store;
    this.access = access;
  }
  public Snapshot read(Actor actor) {
    return store.read(access.permits(actor, "models.manage", null, null));
  }
  public Snapshot update(Actor actor, Settings settings) {
    access.require(actor, "models.manage", null, null);
    return store.update(settings);
  }
  public void recordAsr(UUID scope, UUID chunkId, long audioMs) {
    store.recordAsr(scope, chunkId, audioMs);
  }
}
