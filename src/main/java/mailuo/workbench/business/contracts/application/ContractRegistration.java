package mailuo.workbench.business.contracts.application;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import mailuo.workbench.business.contracts.api.ContractLifecycle;
import mailuo.workbench.business.contracts.api.ContractRecord;
import mailuo.workbench.business.contracts.port.out.ContractRegister;
import mailuo.workbench.business.crm.api.CrmPositionAccess;
import mailuo.workbench.business.crm.api.CustomerDirectory;
import mailuo.workbench.platform.identity.api.Actor;

public final class ContractRegistration {
  private final ContractRegister register;
  private final CustomerDirectory customers;
  private final CrmPositionAccess access;
  private final Clock clock;

  public ContractRegistration(ContractRegister register, CustomerDirectory customers, CrmPositionAccess access) {
    this(register, customers, access, Clock.systemUTC());
  }

  public ContractRegistration(ContractRegister register, CustomerDirectory customers, CrmPositionAccess access, Clock clock) {
    this.register = register;
    this.customers = customers;
    this.access = access;
    this.clock = clock;
  }

  public ContractRecord create(Actor actor, String id, String number, String title, String customerId,
      Long expected) {
    if (expected == null || expected != 0) throw new IllegalArgumentException("合同首次登记须指定版本 0");
    var record = new ContractRecord(id, number, title, customerId, 1);
    var customer = customers.requireReadable(actor, record.customerId());
    access.requireMaintain(actor, customer.organizationId(), customer.type());
    if (!customer.enabled()) throw new IllegalStateException("客户已停用，无法登记合同");
    return register.register(record, customer.organizationId(),
        ContractLifecycle.Snapshot.register(null, actor.employeeId(), Instant.ofEpochMilli(clock.millis())));
  }

  public Optional<ContractRecord> find(Actor actor, String id) {
    var record = register.find(id);
    if (record.isPresent()) {
      try {
        customers.requireReadable(actor, record.get().customerId());
      } catch (CustomerDirectory.Missing inaccessible) {
        return Optional.empty();
      }
    }
    return record;
  }
}
