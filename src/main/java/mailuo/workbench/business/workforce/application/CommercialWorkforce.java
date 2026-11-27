package mailuo.workbench.business.workforce.application;

import java.time.Clock;
import java.util.*;
import java.util.stream.Collectors;
import mailuo.workbench.business.crm.api.CrmPositionAccess;
import mailuo.workbench.business.crm.api.CustomerAssignees;
import mailuo.workbench.business.crm.api.CustomerPermissions;
import mailuo.workbench.business.workforce.api.CommercialStaff.*;
import mailuo.workbench.business.crm.api.MarketPositions;
import mailuo.workbench.business.workforce.port.out.CommercialStaffStore;
import mailuo.workbench.platform.directory.api.DirectoryQuery.Appointment;
import mailuo.workbench.platform.directory.api.DirectoryQuery.AssignmentPerson;
import mailuo.workbench.platform.directory.api.DirectoryQuery.Person;
import mailuo.workbench.platform.directory.api.DirectoryQuery.Position;
import mailuo.workbench.platform.directory.api.Classification;
import mailuo.workbench.business.crm.api.CustomerCard.Type;
import mailuo.workbench.platform.directory.api.DirectoryRoster;
import mailuo.workbench.platform.directory.api.DirectoryRoster.PersonAppointments;
import mailuo.workbench.platform.directory.api.ClassificationQuery;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.ResourceAccess;
import mailuo.workbench.platform.identity.api.AccessDenied;

public final class CommercialWorkforce implements CrmPositionAccess, MarketPositions, CustomerAssignees {
  private final DirectoryRoster directory;
  private final ClassificationQuery references;
  private final ResourceAccess access;
  private final CommercialStaffStore store;
  private final Clock clock;

  public CommercialWorkforce(DirectoryRoster directory, ClassificationQuery references, ResourceAccess access,
                             CommercialStaffStore store, Clock clock) {
    this.directory = directory;
    this.references = references;
    this.access = access;
    this.store = store;
    this.clock = clock;
  }

  private record Duties(Set<String> people, Set<String> companies, Map<String, String> marketPositions) {
    Set<String> managed(Type type) { return type == Type.PERSON ? people : companies; }
  }

  private static boolean grants(Map<String, Binding> bindings, Appointment period, Capability capability) {
    var binding = bindings.get(period.positionId());
    return binding != null && binding.organizationId().equals(period.organizationId())
        && binding.capabilities().contains(capability);
  }

  private Duties duties(Actor actor) {
    var periods = directory.appointmentsAt(actor.employeeId(), clock.instant());
    var bindings = store.bindings(periods.stream().map(Appointment::positionId).collect(Collectors.toSet()));
    var people = new HashSet<String>();
    var companies = new HashSet<String>();
    var marketing = new HashMap<String, String>();
    for (var period : periods) {
      boolean both = grants(bindings, period, Capability.CUSTOMER_MAINTAINER);
      if (both || grants(bindings, period, Capability.CUSTOMER_PERSON_MAINTAINER)) people.add(period.organizationId());
      if (both || grants(bindings, period, Capability.CUSTOMER_COMPANY_MAINTAINER)) companies.add(period.organizationId());
      if (grants(bindings, period, Capability.MARKETING)) marketing.put(period.positionId(), period.organizationId());
    }
    return new Duties(Set.copyOf(people), Set.copyOf(companies), Map.copyOf(marketing));
  }

  @Override public Map<String, String> currentPositions(Actor actor) {
    return available(actor) ? duties(actor).marketPositions() : Map.of();
  }

  @Override public Map<String, AssignmentPerson> status(String organizationId, Collection<String> personIds) {
    return eligible(organizationId, directory.personAppointments(personIds, clock.instant()));
  }

  private Map<String, AssignmentPerson> eligible(String organizationId, List<PersonAppointments> staff) {
    var posts = staff.stream().flatMap(s -> s.current().stream()).map(Appointment::positionId)
        .collect(Collectors.toSet());
    var bindings = store.bindings(posts);
    var result = new HashMap<String, AssignmentPerson>();
    for (var employee : staff) {
      var person = employee.person();
      boolean available = employee.current().stream().anyMatch(a -> organizationId.equals(a.organizationId())
          || grants(bindings, a, Capability.MARKETING));
      result.put(person.id(), new AssignmentPerson(person.id(), person.displayName(), available));
    }
    return result;
  }

  @Override public List<Person> candidates(String organizationId, String query) {
    var now = clock.instant();
    var local = directory.workingPeopleIn(organizationId, now, query);
    if (query.isBlank()) return local;
    var people = new HashMap<String, Person>();
    local.forEach(p -> people.put(p.id(), p));
    var exact = directory.personAppointmentsByExactNameOrId(query, now);
    for (var p : eligible(organizationId, exact).values()) {
      if (p.available()) people.putIfAbsent(p.id(), new Person(p.id(), p.displayName()));
    }
    return people.values().stream().sorted(Comparator.comparing(Person::displayName).thenComparing(Person::id)).toList();
  }

  private boolean available(Actor actor) {
    return !directory.unavailableForWork(actor.employeeId());
  }

  private boolean roleCanRead(Actor actor, String org, Type type) {
    return access.permits(actor, "customers.read", org, null)
        || access.permits(actor, "customers.manage", org, null)
        || access.permits(actor, CustomerPermissions.read(type), org, null);
  }

  private static Set<String> union(Set<String> people, Set<String> companies) {
    var orgs = new HashSet<>(people);
    orgs.addAll(companies);
    return orgs;
  }

  private boolean roleMayReadCustomers(Actor actor) {
    return actor.hasPermission("customers.read") || actor.hasPermission("customers.manage")
        || actor.hasPermission(CustomerPermissions.read(Type.PERSON)) || actor.hasPermission(CustomerPermissions.read(Type.COMPANY));
  }

  private Set<String> readable(Actor actor, Duties duties, Type type) {
    if (!roleMayReadCustomers(actor)) return duties.managed(type);
    var orgs = new HashSet<>(duties.managed(type));
    for (var org : directory.allOrganizations()) if (roleCanRead(actor, org.id(), type)) orgs.add(org.id());
    return orgs;
  }

  @Override public Set<String> readableOrganizations(Actor actor) {
    if (!available(actor)) return Set.of();
    var current = duties(actor);
    return union(readable(actor, current, Type.PERSON), readable(actor, current, Type.COMPANY));
  }

  @Override public Set<String> readableOrganizations(Actor actor, Type type) {
    return available(actor) ? readable(actor, duties(actor), type) : Set.of();
  }

  @Override public boolean canRead(Actor actor, String org) {
    return canRead(actor, org, Type.PERSON) || canRead(actor, org, Type.COMPANY);
  }

  @Override public boolean canRead(Actor actor, String org, Type type) {
    return available(actor) && (roleCanRead(actor, org, type) || duties(actor).managed(type).contains(org));
  }

  @Override public boolean canMaintain(Actor actor, String org) {
    if (!available(actor)) return false;
    var current = duties(actor);
    return current.people().contains(org) || current.companies().contains(org);
  }

  @Override public boolean canMaintain(Actor actor, String org, Type type) {
    return available(actor) && duties(actor).managed(type).contains(org);
  }

  @Override public boolean canImport(Actor actor, String org, Type type) {
    return access.permits(actor, CustomerPermissions.batchImport(type), org, null) && canMaintain(actor, org, type);
  }

  @Override public void requireMaintain(Actor actor, String org) {
    if (!canMaintain(actor, org)) throw new AccessDenied();
  }

  public Context context(Actor actor) {
    boolean configure = access.permits(actor, "permissions.manage", null, null);
    if (!available(actor)) return new Context(List.of(), List.of(), List.of(), false, false, List.of(), Map.of(), List.of(), false);
    boolean manageUnitNatures = access.permits(actor, "directory.manage", null, null);
    var duties = duties(actor);
    var people = readable(actor, duties, Type.PERSON);
    var companies = readable(actor, duties, Type.COMPANY);
    var visible = union(people, companies).stream().flatMap(id -> directory.findOrganization(id).stream())
        .map(org -> new Option(org.id(), org.displayName())).sorted(Comparator.comparing(Option::name).thenComparing(Option::id)).toList();
    var managed = visible.stream().filter(o -> duties.people().contains(o.id()) || duties.companies().contains(o.id())).toList();
    var scopes = Map.of(Type.PERSON, customerScope(actor, visible, people, duties.people(), Type.PERSON),
        Type.COMPANY, customerScope(actor, visible, companies, duties.companies(), Type.COMPANY));
    var classifications = visible.isEmpty() ? List.<Classification>of() : references.classifications();
    var categories = classifications.stream().filter(item -> item.kind() == Classification.Kind.GENERAL)
        .filter(Classification::enabled).map(c -> new Option(c.id(), c.name())).toList();
    var unitNatures = companies.isEmpty() ? List.<Classification>of() : classifications.stream()
        .filter(item -> item.kind() == Classification.Kind.CUSTOMER_UNIT_NATURE).toList();
    var marketPositionIds = duties.marketPositions().keySet().stream().sorted().toList();
    return new Context(managed, visible, categories, configure, !marketPositionIds.isEmpty(), marketPositionIds, scopes,
        unitNatures, manageUnitNatures);
  }

  private CustomerScope customerScope(Actor actor, List<Option> visible, Set<String> readable, Set<String> managed, Type type) {
    var readableOrganizations = visible.stream().filter(o -> readable.contains(o.id())).toList();
    var writable = visible.stream().filter(o -> managed.contains(o.id())).toList();
    var importable = writable.stream()
        .filter(o -> access.permits(actor, CustomerPermissions.batchImport(type), o.id(), null)).toList();
    if (type != Type.PERSON)
      return new CustomerScope(readableOrganizations, writable, importable, List.of(), List.of(), List.of(), List.of());
    var feedbackReadable = readableOrganizations.stream()
        .filter(o -> CustomerPermissions.canReadFeedback(access, actor, o.id())).toList();
    var feedbackWritable = feedbackReadable.stream()
        .filter(o -> access.permits(actor, CustomerPermissions.FEEDBACK_WRITE, o.id(), null)).toList();
    var attributesReadable = readableOrganizations.stream()
        .filter(o -> CustomerPermissions.canReadAttributes(access, actor, o.id(), managed.contains(o.id()))).toList();
    var attributesWritable = attributesReadable.stream()
        .filter(o -> CustomerPermissions.canMaintainAttributes(access, actor, o.id(), managed.contains(o.id()))).toList();
    return new CustomerScope(readableOrganizations, writable, importable, feedbackReadable, feedbackWritable,
        attributesReadable, attributesWritable);
  }

  private void requireConfigure(Actor actor) {
    if (!available(actor)) throw new AccessDenied();
    access.require(actor, "permissions.manage", null, null);
  }

  public List<PositionView> positions(Actor actor) {
    requireConfigure(actor);
    var posts = directory.allPositions();
    var grants = store.bindings(posts.stream().map(Position::id).toList());
    var names = new HashMap<String, String>();
    for (var org : directory.allOrganizations()) names.put(org.id(), org.displayName());
    return posts.stream().map(p -> view(p, names.getOrDefault(p.organizationId(), p.organizationId()), grants.get(p.id())))
        .toList();
  }

  private static PositionView view(Position p, String organizationName, Binding grant) {
    var capabilities = grant != null && p.organizationId().equals(grant.organizationId())
        ? grant.capabilities() : Set.<Capability>of();
    return new PositionView(p.id(), p.displayName(), p.organizationId(), organizationName,
        grant == null ? 0 : grant.version(), capabilities);
  }

  public PositionView configure(Actor actor, String positionId, long version, Set<Capability> capabilities) {
    requireConfigure(actor);
    var post = directory.findPosition(positionId).orElseThrow(() -> new IllegalArgumentException("岗位不存在"));
    var org = directory.findOrganization(post.organizationId()).orElseThrow(() -> new IllegalStateException("岗位归属部门不存在"));
    var binding = new Binding(post.id(), post.organizationId(), capabilities, version);
    store.save(binding);
    return view(post, org.displayName(), new Binding(post.id(), post.organizationId(), capabilities, version + 1));
  }

  private void requireMarketing(Actor actor) {
    if (currentPositions(actor).isEmpty()) throw new AccessDenied();
  }

  public MarketingProfile profile(Actor actor) {
    requireMarketing(actor);
    return store.profile(actor.employeeId());
  }

  public MarketingProfile saveProfile(Actor actor, long version, String region, String industry, String channel) {
    requireMarketing(actor);
    var input = new MarketingProfile(actor.employeeId(), version, region, industry, channel);
    store.save(input);
    return new MarketingProfile(input.personId(), version + 1, input.region(), input.industry(), input.channel());
  }
}
