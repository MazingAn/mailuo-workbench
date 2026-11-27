package mailuo.workbench.business.crm.application;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import mailuo.workbench.business.crm.api.CustomerAttributes.Draft;
import mailuo.workbench.business.crm.api.CustomerAttributes.Profile;
import mailuo.workbench.business.crm.api.CustomerAttributes.View;
import mailuo.workbench.business.crm.api.CustomerDirectory;
import mailuo.workbench.business.crm.api.CustomerPermissions;
import mailuo.workbench.business.crm.api.CrmPositionAccess;
import mailuo.workbench.business.crm.port.out.CustomerAttributesStore;
import mailuo.workbench.platform.directory.api.DirectoryQuery;
import mailuo.workbench.business.crm.api.CustomerCard.Type;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.ResourceAccess;
import mailuo.workbench.platform.identity.api.AccessDenied;

public final class CustomerAttributesService {
  private final CustomerDirectory customers;
  private final ResourceAccess access;
  private final CrmPositionAccess positions;
  private final DirectoryQuery directory;
  private final CustomerAttributesStore store;
  private final CustomerFeedbackCatalog catalog;
  private final Clock clock;

  public CustomerAttributesService(CustomerDirectory customers, ResourceAccess access, CrmPositionAccess positions, DirectoryQuery directory,
      CustomerAttributesStore store, CustomerFeedbackCatalog catalog, Clock clock) {
    this.customers = customers;
    this.access = access;
    this.positions = positions;
    this.directory = directory;
    this.store = store;
    this.catalog = catalog;
    this.clock = clock;
  }

  public View read(Actor actor, String personId) {
    var organizationId = requirePersonOrganization(actor, personId);
    if (!CustomerPermissions.canReadAttributes(access, actor, organizationId,
        positions.canMaintain(actor, organizationId, Type.PERSON))) throw new AccessDenied();
    return new View(current(personId), catalog.dimensions());
  }

  public Profile save(Actor actor, String personId, Draft draft) {
    var organizationId = requirePersonOrganization(actor, personId);
    if (!CustomerPermissions.canMaintainAttributes(access, actor, organizationId,
        positions.canMaintain(actor, organizationId, Type.PERSON))) throw new AccessDenied();
    draft.sections().forEach((category, section) -> catalog.validate(category, section.selections(), section.observation()));
    var previous = current(personId);
    if (previous.sections().equals(draft.sections()) && (previous.version() == draft.version()
        || previous.version() == draft.version() + 1 && actor.employeeId().equals(previous.updatedById()))) return previous;
    if (previous.version() != draft.version()) throw conflict();
    var author = directory.findPerson(actor.employeeId()).orElseThrow(AccessDenied::new);
    var profile = new Profile(personId, previous.version() + 1, draft.sections(), author.id(), author.displayName(),
        Instant.ofEpochMilli(clock.millis()));
    if (!store.save(profile, previous.version())) throw conflict();
    return profile;
  }

  private Profile current(String personId) {
    return store.find(personId).orElseGet(() -> new Profile(personId, 0, Map.of(), null, null, null));
  }

  private String requirePersonOrganization(Actor actor, String personId) {
    var person = customers.requireReadable(actor, personId);
    if (person.type() != Type.PERSON) throw new CustomerDirectory.Missing();
    return person.organizationId();
  }

  private static IllegalStateException conflict() {
    return new IllegalStateException("客户属性已被更新，请读取最新资料后重新编辑");
  }
}
