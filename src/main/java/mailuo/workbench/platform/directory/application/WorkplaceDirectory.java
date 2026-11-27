package mailuo.workbench.platform.directory.application;

import java.time.Clock;
import java.util.*;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import mailuo.workbench.platform.directory.api.WorkplacePeople;
import mailuo.workbench.platform.directory.port.out.DirectoryAdminStore;
import mailuo.workbench.platform.identity.api.*;

/** 已认证在职员工共用工作通讯录；完整人事档案仍由 DirectoryAccess 独立裁决。 */
public final class WorkplaceDirectory implements WorkplacePeople {
  private final DirectoryAdminStore store;
  private final Supplier<Set<String>> protectedAccounts;
  private final Clock clock;
  public WorkplaceDirectory(DirectoryAdminStore store, Supplier<Set<String>> protectedAccounts, Clock clock) {
    this.store=store; this.protectedAccounts=protectedAccounts; this.clock=clock;
  }
  public List<Person> list(Actor actor) {
    if (!actor.superAdmin() && (store.findPerson(actor.employeeId()).isEmpty() || store.unavailableForWork(actor.employeeId())))
      throw new AccessDenied();
    var organizations=store.allOrganizations().stream().collect(Collectors.toMap(o->o.id(),o->o.displayName()));
    var positions=store.allPositions().stream().collect(Collectors.toMap(p->p.id(),p->p.displayName()));
    var now=clock.instant(); var protectedIds=protectedAccounts.get();
    return store.allPeopleWithHistory().stream()
        .filter(row->!protectedIds.contains(row.person().id())&&(row.profile()==null||row.profile().employmentStatus()!=mailuo.workbench.platform.directory.domain.EmployeeProfile.EmploymentStatus.LEFT))
        .map(row->{
          String org=row.profile()==null?null:row.profile().homeOrganizationId();
          var jobs=row.appointments().stream().filter(a->a.effectiveAt(now)).map(a->positions.get(a.positionId()))
              .filter(Objects::nonNull).distinct().sorted().toList();
          return new Person(row.person().id(),row.person().displayName(),org,organizations.get(org),jobs);
        }).sorted(Comparator.comparing(Person::name).thenComparing(Person::id)).toList();
  }
}
