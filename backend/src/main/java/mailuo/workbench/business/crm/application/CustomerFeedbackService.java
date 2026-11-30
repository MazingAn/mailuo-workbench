package mailuo.workbench.business.crm.application;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import mailuo.workbench.business.crm.api.CustomerDirectory;
import mailuo.workbench.business.crm.api.CustomerFeedback;
import mailuo.workbench.business.crm.api.CustomerFeedback.Category;
import mailuo.workbench.business.crm.api.CustomerFeedback.Dimension;
import mailuo.workbench.business.crm.api.CustomerFeedback.Draft;
import mailuo.workbench.business.crm.api.CustomerFeedback.Editor;
import mailuo.workbench.business.crm.api.CustomerFeedback.Entry;
import mailuo.workbench.business.crm.api.CustomerFeedback.Page;
import mailuo.workbench.business.crm.api.CustomerPermissions;
import mailuo.workbench.business.crm.port.out.CustomerFeedbackStore;
import mailuo.workbench.platform.directory.api.DirectoryQuery;
import mailuo.workbench.business.crm.api.CustomerCard;
import mailuo.workbench.business.crm.api.CustomerCard.Type;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.ResourceAccess;
import mailuo.workbench.platform.identity.api.AccessDenied;

public final class CustomerFeedbackService {
  private final CustomerDirectory customers;
  private final ResourceAccess access;
  private final DirectoryQuery directory;
  private final CustomerFeedbackStore store;
  private final CustomerFeedbackCatalog catalog;
  private final Clock clock;

  public CustomerFeedbackService(CustomerDirectory customers, ResourceAccess access, DirectoryQuery directory,
      CustomerFeedbackStore store, CustomerFeedbackCatalog catalog, Clock clock) {
    this.customers = customers;
    this.access = access;
    this.directory = directory;
    this.store = store;
    this.catalog = catalog;
    this.clock = clock;
  }

  public Page list(Actor actor, String personId, Category category, int offset, int limit) {
    requireFeedbackReader(actor, personId);
    if (offset < 0 || offset > 1_000_000 || limit < 1 || limit > 100)
      throw new IllegalArgumentException("评价分页范围无效");
    var items = store.list(personId, category, offset, limit + 1);
    return new Page(items.subList(0, Math.min(limit, items.size())), items.size() > limit);
  }

  public List<Dimension> dimensions(Actor actor, String personId) {
    requireFeedbackReader(actor, personId);
    return catalog.dimensions();
  }

  public Editor editor(Actor actor, String personId, String entryId) {
    var person = requireFeedbackWriter(actor, personId);
    var entry = entryId == null ? null : store.find(personId, entryId).orElseThrow(CustomerFeedback.Missing::new);
    if (entry != null && !entry.authorId().equals(actor.employeeId())) throw new AccessDenied();
    return new Editor(person.name(), catalog.dimensions(), entry);
  }

  public Entry save(Actor actor, String personId, Draft draft) {
    requireFeedbackWriter(actor, personId);
    catalog.validate(draft);
    var previous = store.find(personId, draft.id()).orElse(null);
    var now = Instant.ofEpochMilli(clock.millis());
    String authorName;
    Instant createdAt;
    if (previous == null) {
      if (draft.version() != 0) throw conflict();
      authorName = directory.findPerson(actor.employeeId()).map(DirectoryQuery.Person::displayName)
          .orElseThrow(AccessDenied::new);
      createdAt = now;
    } else {
      if (!previous.authorId().equals(actor.employeeId())) throw new AccessDenied();
      if (previous.version() == draft.version() + 1 && previous.matches(draft)) return previous;
      if (previous.version() != draft.version()) throw conflict();
      if (previous.matches(draft)) return previous;
      authorName = previous.authorName();
      createdAt = previous.createdAt();
    }
    var entry = new Entry(draft.id(), draft.version() + 1, draft.category(), draft.source(), draft.observedOn(),
        draft.observation(), draft.guidance(), draft.selections(), actor.employeeId(), authorName, createdAt, now);
    if (store.save(personId, entry, draft.version())) return entry;
    return store.find(personId, entry.id())
        .filter(saved -> saved.authorId().equals(entry.authorId()) && saved.version() == entry.version()
            && saved.matches(draft))
        .orElseThrow(CustomerFeedbackService::conflict);
  }

  private void requireFeedbackReader(Actor actor, String personId) {
    var person = requirePerson(actor, personId);
    if (!CustomerPermissions.canReadFeedback(access, actor, person.organizationId())) throw new AccessDenied();
  }

  private CustomerCard requireFeedbackWriter(Actor actor, String personId) {
    var person = requirePerson(actor, personId);
    access.require(actor, CustomerPermissions.FEEDBACK_WRITE, person.organizationId(), null);
    return person;
  }

  private CustomerCard requirePerson(Actor actor, String personId) {
    var person = customers.requireReadable(actor, personId);
    if (person.type() != Type.PERSON) throw new CustomerDirectory.Missing();
    return person;
  }

  private static IllegalStateException conflict() {
    return new IllegalStateException("评价已变更，请刷新后重新编辑");
  }
}
