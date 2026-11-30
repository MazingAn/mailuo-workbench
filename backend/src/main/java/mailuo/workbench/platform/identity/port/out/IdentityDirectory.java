package mailuo.workbench.platform.identity.port.out;

import java.time.Instant;
import java.util.Optional;
import java.util.Set;

/** 身份域需要的目录事实；由装配边界转换，身份域不依赖目录域。 */
public interface IdentityDirectory {
  record Person(String id, String displayName) {}
  record Organization(String id, String parentOrganizationId) {}
  Optional<Person> findPerson(String id);
  Optional<Organization> findOrganization(String id);
  boolean unavailableForWork(String id);
  Set<String> departmentsAt(String person, Instant at);
}
