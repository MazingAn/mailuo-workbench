package mailuo.workbench.business.workforce.application;

import java.util.stream.Collectors;
import mailuo.workbench.business.crm.api.CrmPositionAccess;
import mailuo.workbench.business.crm.api.CustomerDirectory;
import mailuo.workbench.business.workforce.api.MarketFollowUp;
import mailuo.workbench.business.workforce.api.MarketFollowUp.CustomerItem;
import mailuo.workbench.business.workforce.api.MarketFollowUp.CustomerPage;
import mailuo.workbench.business.workforce.api.MarketFollowUp.Item;
import mailuo.workbench.business.workforce.port.out.FollowUpStore;
import mailuo.workbench.platform.directory.api.DirectoryQuery;
import mailuo.workbench.platform.identity.api.Actor;

public final class CustomerFollowUpHistory {
  private final CustomerDirectory customers;
  private final CrmPositionAccess access;
  private final DirectoryQuery directory;
  private final FollowUpStore store;
  private final java.time.Clock clock;

  public CustomerFollowUpHistory(CustomerDirectory customers, CrmPositionAccess access,
      DirectoryQuery directory, FollowUpStore store) {
    this(customers,access,directory,store,java.time.Clock.systemUTC());
  }
  public CustomerFollowUpHistory(CustomerDirectory customers, CrmPositionAccess access,
      DirectoryQuery directory, FollowUpStore store,java.time.Clock clock) {
    this.customers = customers;
    this.access = access;
    this.directory = directory;
    this.store = store;
    this.clock = clock;
  }

  /** 客户维护岗位登记访谈，复用市场跟进同一记录；不暗中改变负责人或私人任务。 */
  public CustomerItem record(Actor actor, MarketFollowUp.Input input) {
    var card=customers.requireReadable(actor,input.customerId());
    access.requireMaintain(actor,card.organizationId(),card.type());
    if(input.taskId()!=null)throw new IllegalArgumentException("客户访谈请单独在本人待办中关联任务");
    var row=store.record(actor.employeeId(),input,clock.instant());
    var name=directory.personNames(java.util.Set.of(actor.employeeId())).getOrDefault(actor.employeeId(),actor.employeeId());
    return new CustomerItem(row.id(),row.customerId(),row.subject(),row.outcome(),row.nextStep(),row.recordedBy(),name,row.recordedAt());
  }

  public CustomerItem detail(Actor actor, String customerId, String id) {
    var card = customers.requireReadable(actor, customerId);
    access.requireMaintain(actor, card.organizationId(), card.type());
    var row = store.find(customerId, id).orElseThrow(CustomerDirectory.Missing::new);
    var name = directory.personNames(java.util.Set.of(row.recordedBy())).getOrDefault(row.recordedBy(), row.recordedBy());
    return new CustomerItem(id, customerId, row.subject(), row.outcome(), row.nextStep(),
        row.recordedBy(), name, row.recordedAt());
  }

  public CustomerPage read(Actor actor, String customerId, int page, int size) {
    var card = customers.requireReadable(actor, customerId);
    access.requireMaintain(actor, card.organizationId(), card.type());
    var rows = store.customerHistory(customerId, MarketFollowUp.pageOffset(page, size), size + 1);
    var items = rows.subList(0, Math.min(size, rows.size()));
    var names = directory.personNames(items.stream().map(Item::recordedBy).collect(Collectors.toSet()));
    return new CustomerPage(items.stream().map(row -> new CustomerItem(row.id(), customerId, row.subject(),
        row.outcome(), row.nextStep(), row.recordedBy(), names.getOrDefault(row.recordedBy(), row.recordedBy()),
        row.recordedAt())).toList(), rows.size() > size);
  }
}
