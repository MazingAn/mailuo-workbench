package mailuo.workbench.business.workforce.application;

import java.time.Clock;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import mailuo.workbench.business.crm.api.MarketCustomerAccess;
import mailuo.workbench.business.workforce.api.MarketFollowUp;
import mailuo.workbench.business.workforce.api.MarketFollowUp.Input;
import mailuo.workbench.business.workforce.api.MarketFollowUp.Item;
import mailuo.workbench.business.workforce.api.MarketFollowUp.Page;
import mailuo.workbench.business.workforce.port.out.FollowUpStore;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.task.api.TaskReferences;

public final class MarketFollowUps {
  private final MarketCustomerAccess customers;
  private final TaskReferences tasks;
  private final FollowUpStore store;
  private final Clock clock;

  public MarketFollowUps(MarketCustomerAccess customers, TaskReferences tasks, FollowUpStore store, Clock clock) {
    this.customers = customers;
    this.tasks = tasks;
    this.store = store;
    this.clock = clock;
  }

  public Item record(Actor actor, Input input) {
    requireRecordAccess(actor, input);
    return store.record(actor.employeeId(), input, clock.instant());
  }

  public Item readCommitted(Actor actor, Input input) {
    requireRecordAccess(actor, input);
    return store.readCommitted(actor.employeeId(), input);
  }

  private void requireRecordAccess(Actor actor, Input input) {
    customers.requireAssigned(actor, input.customerId());
    if (input.taskId() != null && !tasks.readableIds(actor, Set.of(input.taskId())).contains(input.taskId()))
      throw new TaskReferences.Unavailable();
  }

  public Page history(Actor actor, String customerId, int page, int size) {
    var customer = customers.requireAssigned(actor, customerId);
    var rows = store.history(actor.employeeId(), customerId, MarketFollowUp.pageOffset(page, size), size + 1);
    var items = rows.subList(0, Math.min(size, rows.size()));
    var ids = items.stream().map(Item::taskId).filter(Objects::nonNull).collect(Collectors.toSet());
    var readable = tasks.readableIds(actor, ids);
    return new Page(customer, items.stream()
        .map(item -> item.taskId() == null || readable.contains(item.taskId()) ? item : item.withoutTask())
        .toList(), rows.size() > size);
  }
}
