package mailuo.workbench.bootstrap.wiring;

import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import mailuo.workbench.platform.directory.api.DirectoryQuery;
import mailuo.workbench.platform.identity.port.out.IdentityDirectory;

/** 两个上下文在应用装配处对齐，只投影身份校验所需的事实。 */
public record DirectoryIdentityView(DirectoryQuery source) implements IdentityDirectory {
  @Override public Optional<Person> findPerson(String id) {
    return source.findPerson(id).map(person -> new Person(person.id(), person.displayName()));
  }
  @Override public Optional<Organization> findOrganization(String id) {
    return source.findOrganization(id).map(org -> new Organization(org.id(), org.parentOrganizationId()));
  }
  @Override public boolean unavailableForWork(String id) { return source.unavailableForWork(id); }
  @Override public Set<String> departmentsAt(String id, Instant at) {
    return source.appointmentsAt(id, at).stream().map(DirectoryQuery.Appointment::organizationId).collect(Collectors.toUnmodifiableSet());
  }
}
