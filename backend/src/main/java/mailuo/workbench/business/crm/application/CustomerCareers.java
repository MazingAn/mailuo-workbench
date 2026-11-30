package mailuo.workbench.business.crm.application;

import java.util.List;
import mailuo.workbench.business.crm.api.CrmPositionAccess;
import mailuo.workbench.business.crm.api.CustomerCareer.Appointment;
import mailuo.workbench.business.crm.api.CustomerCareer.Page;
import mailuo.workbench.business.crm.api.CustomerDirectory;
import mailuo.workbench.business.crm.port.out.CustomerCareerStore;
import mailuo.workbench.business.crm.api.CustomerCard.Type;
import mailuo.workbench.platform.identity.api.Actor;

public final class CustomerCareers {
  private final CustomerDirectory customers;
  private final CrmPositionAccess access;
  private final CustomerCareerStore store;

  public CustomerCareers(CustomerDirectory customers, CrmPositionAccess access, CustomerCareerStore store) {
    this.customers = customers;
    this.access = access;
    this.store = store;
  }

  public Page<Appointment> appointments(Actor actor, String personId, int offset, int limit) {
    requirePerson(actor, personId, false);
    validatePage(offset, limit);
    return page(store.appointments(personId, offset, limit + 1), limit);
  }

  public Appointment saveAppointment(Actor actor, String personId, Appointment appointment) {
    requirePerson(actor, personId, true);
    return store.saveAppointment(personId, appointment);
  }

  private void requirePerson(Actor actor, String personId, boolean editing) {
    var person = customers.requireReadable(actor, personId);
    if (person.type() != Type.PERSON) throw new CustomerDirectory.Missing();
    if (editing) access.requireMaintain(actor, person.organizationId(), Type.PERSON);
  }

  private static void validatePage(int offset, int limit) {
    if (offset < 0 || offset > 1_000_000 || limit < 1 || limit > 100)
      throw new IllegalArgumentException("经历分页范围无效");
  }

  private static <T> Page<T> page(List<T> records, int limit) {
    return new Page<>(records.subList(0, Math.min(limit, records.size())), records.size() > limit);
  }
}
