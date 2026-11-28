package mailuo.workbench.business.crm.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import mailuo.workbench.business.crm.api.CustomerDirectory.CompanyMatch;
import mailuo.workbench.business.crm.api.CustomerCard;

public interface CustomerStore {
  Optional<CustomerCard> findActive(String id);
  Optional<CustomerCard> findActiveByNumber(String customerNumber);
  record NamedCustomer(String id, String name, String organizationId, CustomerCard.Type type) {}
  List<NamedCustomer> activeNames(Set<String> ids);

  /** limit 为 0 时供原管理接口读取全部可见记录。 */
  List<CustomerCard> search(Scopes scopes, Search search, int offset, int limit);
  List<CustomerCard> exact(Scopes scopes, List<String> terms, int limit);
  List<CustomerCard> exactIdentities(Scopes scopes, String term, int limit);
  boolean uniqueAffiliatedName(String companyId, String personName, String expectedPersonId);

  record Scopes(Set<String> people, Set<String> companies) {}
  record Search(String query, CustomerCard.Type type, String companyId, boolean enabledOnly) {}

  List<CustomerCard> matchCompanies(Set<String> organizations, String query, int limit);
  void forEachCompanyName(Set<String> organizations, Consumer<CompanyMatch> action);
  Map<String, String> companyNames(Set<String> organizations, Set<String> ids);
  boolean hasAffiliatedPeople(String companyId);
  boolean idInUse(String id);

  record Creation(CustomerCard saved, String currentOrganizationId) {}

  Optional<Creation> findCreation(String operationKey, String employeeId, CustomerCard requested);
  Creation insert(CustomerCard card, String operationKey, String employeeId);
  default CustomerCard insert(CustomerCard card) { return insert(card, null, null).saved(); }
  CustomerCard update(CustomerCard card);
  void delete(String id, long version, Instant deletedAt);
}
