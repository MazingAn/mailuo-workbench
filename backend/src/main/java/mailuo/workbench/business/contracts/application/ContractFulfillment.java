package mailuo.workbench.business.contracts.application;

import java.time.Clock;
import java.time.Instant;
import mailuo.workbench.business.contracts.api.ContractLifecycle;
import mailuo.workbench.business.contracts.api.ContractLifecycle.Update;
import mailuo.workbench.business.contracts.api.ContractLifecycle.View;
import mailuo.workbench.business.contracts.port.out.ContractLifecycleStore;
import mailuo.workbench.platform.identity.api.Actor;

public final class ContractFulfillment {
  private final ContractManagement contracts;
  private final ContractLifecycleStore store;
  private final Clock clock;

  public ContractFulfillment(ContractManagement contracts, ContractLifecycleStore store, Clock clock) {
    this.contracts = contracts;
    this.store = store;
    this.clock = clock;
  }

  public View read(Actor actor, String id) {
    var access = contracts.requireLifecycleMaintenance(actor, id);
    return new View(access.state().forReader(access.canReadMaterial()), access.state().nextStatuses());
  }

  public View update(Actor actor, String id, Update input) {
    var access = contracts.requireLifecycleMaintenance(actor, id);
    var before = access.state();
    var next = before.advance(input, actor.employeeId(), Instant.ofEpochMilli(clock.millis()), access.canReadMaterial());
    if (before != next && !store.saveLifecycle(id, before.version(), next)) throw ContractLifecycle.conflict();
    return new View(next.forReader(access.canReadMaterial()), next.nextStatuses());
  }
}
