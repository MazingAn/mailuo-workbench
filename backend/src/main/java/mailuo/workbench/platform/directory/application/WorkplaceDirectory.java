package mailuo.workbench.platform.directory.application;

import java.time.Clock;
import java.util.*;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import mailuo.workbench.platform.directory.api.DirectoryQuery.Appointment;
import mailuo.workbench.platform.directory.api.DirectoryQuery.Organization;
import mailuo.workbench.platform.directory.api.WorkplacePeople;
import mailuo.workbench.platform.directory.port.out.DirectoryAdminStore;
import mailuo.workbench.platform.directory.port.out.DirectoryAdminStore.Assignee;
import mailuo.workbench.platform.identity.api.*;

/** 已认证在职员工共用工作通讯录；完整人事档案仍由 DirectoryAccess 独立裁决。 */
public final class WorkplaceDirectory implements WorkplacePeople {
  private final DirectoryAdminStore store;
  private final Supplier<Set<String>> protectedAccounts;
  private final Clock clock;

  public WorkplaceDirectory(DirectoryAdminStore store, Supplier<Set<String>> protectedAccounts, Clock clock) {
    this.store = store;
    this.protectedAccounts = protectedAccounts;
    this.clock = clock;
  }

  private void requireWorkplaceAccess(Actor actor) {
    if (!actor.superAdmin() && (store.findPerson(actor.employeeId()).isEmpty() || store.unavailableForWork(actor.employeeId())))
      throw new AccessDenied();
  }

  private List<Assignee> currentEmployees(Actor actor) {
    requireWorkplaceAccess(actor);
    return visibleEmployees(store.availableAssignees(actor.employeeId(), List.of(), true));
  }

  private List<Assignee> visibleEmployees(List<Assignee> employees) {
    var protectedIds = protectedAccounts.get();
    // The store projects one record per person, including staff with no active appointment.
    return employees.stream()
        .filter(person -> !protectedIds.contains(person.id()))
        .sorted(Comparator.comparing(Assignee::displayName).thenComparing(Assignee::id)).toList();
  }

  @Override public Roster roster(Actor actor) {
    var names = currentEmployees(actor).stream().map(Assignee::displayName).toList();
    return new Roster(names.size(), names);
  }

  @Override public DepartmentRoster departmentRoster(Actor actor, String department) {
    var employees = currentEmployees(actor);
    var organizations = store.allOrganizations();
    var paths = departmentPaths(organizations);
    var query = departmentQuery(department);
    var matches = matches(organizations, paths, query);
    if (matches.isEmpty()) return new DepartmentRoster(DepartmentStatus.NOT_FOUND, null, null, null, List.of());
    if (matches.size() > 1) return new DepartmentRoster(DepartmentStatus.AMBIGUOUS, null, null, null,
        matches.stream().map(org -> paths.get(org.id())).sorted().toList());
    var org = matches.getFirst();
    var names = employees.stream().filter(person -> org.id().equals(person.organizationId())).map(Assignee::displayName).toList();
    return new DepartmentRoster(DepartmentStatus.FOUND, org.id(), paths.get(org.id()), new Roster(names.size(), names), List.of());
  }

  @Override public List<Person> list(Actor actor) {
    return identities(currentEmployees(actor));
  }

  @Override public List<Person> byExactNameOrId(Actor actor, String literal) {
    requireWorkplaceAccess(actor);
    if (literal == null || literal.isBlank()) return List.of();
    return identities(visibleEmployees(store.availableAssigneesByExactNameOrId(literal)));
  }

  private List<Person> identities(List<Assignee> employees) {
    if (employees.isEmpty()) return List.of();
    var organizations = store.allOrganizations();
    var names = organizations.stream().collect(Collectors.toMap(Organization::id, Organization::displayName));
    var paths = departmentPaths(organizations);
    var managed = new HashMap<String,List<String>>();
    for (var organization : organizations) {
      if (organization.managerPersonId() != null)
        managed.computeIfAbsent(organization.managerPersonId(), ignored -> new ArrayList<>()).add(paths.get(organization.id()));
    }
    managed.values().forEach(departments -> departments.sort(String::compareTo));
    var positions = store.allPositions().stream().collect(Collectors.toMap(p -> p.id(), p -> p.displayName()));
    var jobs = new HashMap<String, List<String>>();
    for (var row : store.personAppointments(employees.stream().map(Assignee::id).toList(), clock.instant())) {
      jobs.put(row.person().id(), row.current().stream().map(Appointment::positionId).map(positions::get)
          .filter(Objects::nonNull).distinct().sorted().toList());
    }
    return employees.stream().map(p -> new Person(p.id(), p.displayName(), p.organizationId(),
        names.get(p.organizationId()), jobs.getOrDefault(p.id(), List.of()), managed.getOrDefault(p.id(), List.of()))).toList();
  }

  @Override public DepartmentManager departmentManager(Actor actor, String department) {
    var employees = currentEmployees(actor);
    var query = departmentQuery(department);
    var organizations = store.allOrganizations();
    var paths = departmentPaths(organizations);
    var matches = matches(organizations, paths, query);
    if (matches.isEmpty()) return new DepartmentManager(ManagerStatus.NOT_FOUND, null, null, List.of());
    if (matches.size() > 1) {
      var candidates = matches.stream().map(org -> paths.get(org.id())).sorted().toList();
      return new DepartmentManager(ManagerStatus.AMBIGUOUS, null, null, candidates);
    }
    var org = matches.getFirst();
    var departmentName = paths.get(org.id()).equals(query) ? query : org.displayName();
    var managerId = org.managerPersonId();
    if (managerId == null) return new DepartmentManager(ManagerStatus.UNASSIGNED, departmentName, null, List.of());
    var name = employees.stream().filter(employee -> employee.id().equals(managerId)).map(Assignee::displayName).findFirst().orElse(null);
    return new DepartmentManager(name == null ? ManagerStatus.UNAVAILABLE : ManagerStatus.FOUND, departmentName, name, List.of());
  }

  private static String departmentQuery(String department) {
    if (department == null || department.isBlank()) throw new IllegalArgumentException("请输入部门名称");
    return department.strip().replace('／', '/');
  }

  private static List<Organization> matches(List<Organization> organizations, Map<String,String> paths, String query) {
    var exact = organizations.stream().filter(org -> org.displayName().equals(query) || query.equals(paths.get(org.id()))).toList();
    if (exact.isEmpty() && query.equals("市场部"))
      return organizations.stream().filter(org -> Set.of("市场营销部", "市场销售部").contains(org.displayName())).toList();
    return exact;
  }

  private static Map<String,String> departmentPaths(List<Organization> visible) {
    var byId = visible.stream().collect(Collectors.toMap(Organization::id, org -> org));
    var paths = new HashMap<String,String>();
    for (var org : visible) paths.put(org.id(), departmentPath(org, byId));
    var pathCounts = paths.values().stream().collect(Collectors.groupingBy(path -> path, Collectors.counting()));
    var nameCounts = visible.stream().collect(Collectors.groupingBy(Organization::displayName, Collectors.counting()));
    paths.replaceAll((id, path) -> pathCounts.get(path) > 1 || nameCounts.getOrDefault(path, 0L) > 1
        ? path + "（" + id + "）" : path);
    return paths;
  }

  private static String departmentPath(Organization org, Map<String, Organization> byId) {
    var parts = new ArrayDeque<String>();
    var seen = new HashSet<String>();
    while (org != null && seen.add(org.id())) {
      parts.addFirst(org.displayName());
      org = byId.get(org.parentOrganizationId());
    }
    return String.join("/", parts);
  }
}
