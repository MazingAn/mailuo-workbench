package mailuo.workbench.business.crm.application;

import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.BiPredicate;
import java.util.stream.Collectors;
import mailuo.workbench.business.crm.api.CrmPositionAccess;
import mailuo.workbench.business.crm.api.CustomerDirectory;
import mailuo.workbench.business.crm.api.CustomerIdentityQuery;
import mailuo.workbench.business.crm.api.CustomerLinks;
import mailuo.workbench.business.crm.port.out.CustomerStore;
import mailuo.workbench.platform.directory.api.DirectoryQuery;
import mailuo.workbench.business.crm.api.CustomerCard;
import mailuo.workbench.business.crm.api.CustomerCard.Type;
import mailuo.workbench.platform.identity.api.Actor;

public final class CrmCustomers implements CustomerIdentityQuery {
  public record Page(List<CustomerCard> items, boolean hasMore, Map<String, String> companyNames) {
    public Page {
      items = List.copyOf(items);
      companyNames = Map.copyOf(companyNames);
    }
  }

  private final CustomerStore store;
  private final DirectoryQuery directory;
  private final BiPredicate<Type, String> enabledCategory;
  private final CrmPositionAccess access;
  private final CustomerLinks links;
  private final Clock clock;

  public CrmCustomers(CustomerStore store, DirectoryQuery directory, Predicate<String> enabledCategory,
      CrmPositionAccess access, CustomerLinks links, Clock clock) {
    this(store, directory, (type, id) -> enabledCategory.test(id), access, links, clock);
  }

  public CrmCustomers(CustomerStore store, DirectoryQuery directory, BiPredicate<Type, String> enabledCategory,
      CrmPositionAccess access, CustomerLinks links, Clock clock) {
    this.store = store;
    this.directory = directory;
    this.enabledCategory = enabledCategory;
    this.access = access;
    this.links = links;
    this.clock = clock;
  }

  public Page search(Actor actor, String query, int offset, int limit) {
    return search(actor, query, offset, limit, null, null, null, false);
  }

  public List<CustomerCard> exactNames(Actor actor, List<String> terms, int limit) {
    if (terms.isEmpty() || terms.size() > 512 || limit < 1 || limit > 51) throw new IllegalArgumentException("客户名称查询无效");
    return store.exact(readableScopes(actor), terms, limit);
  }

  @Override public List<CustomerCard> exactIdentities(Actor actor, String term, int limit) {
    if (term == null || term.isBlank() || term.length() > 200 || term.chars().anyMatch(Character::isISOControl)
        || limit < 1 || limit > 51) throw new IllegalArgumentException("请提供有效的客户名称、已登记别称或编号");
    return store.exactIdentities(readableScopes(actor), term.strip(), limit);
  }

  @Override public Optional<CustomerCard> affiliatedCompany(Actor actor, String personId, boolean requireContact) {
    var person = requireReadable(actor, personId);
    if (person.type() != Type.PERSON || person.companyId() == null) return Optional.empty();
    var organization = store.findActive(person.companyId())
        .filter(card -> card.type() == Type.COMPANY && access.canRead(actor, card.organizationId(), Type.COMPANY));
    if (!requireContact) return organization;
    return organization.filter(card -> card.contactName() != null
        && CustomerCard.lookupKey(person.name()).equals(CustomerCard.lookupKey(card.contactName()))
        && store.uniqueAffiliatedName(card.id(), person.name(), person.id()));
  }

  public Page search(Actor actor, String query, int offset, int limit, CustomerCard.Type type,
      String organizationId, String companyId, boolean enabledOnly) {
    if (offset < 0 || offset > 1_000_000 || limit < 1 || limit > 100)
      throw new IllegalArgumentException("客户查询 offset 须为 0 至 1000000，limit 须为 1 至 100");
    if (query == null || query.length() > 200)
      throw new IllegalArgumentException("客户搜索词最长 200 个字符");
    var readable = readableScopes(actor);
    if (companyId != null) requireCompany(actor, companyId);
    var selected = new CustomerStore.Scopes(inDepartment(readable.people(), organizationId),
        inDepartment(readable.companies(), organizationId));
    var cards = store.search(selected, new CustomerStore.Search(query.strip(), type, companyId, enabledOnly), offset, limit + 1);
    var page = cards.subList(0, Math.min(limit, cards.size()));
    var ids = page.stream().map(CustomerCard::companyId).filter(Objects::nonNull).collect(Collectors.toSet());
    return new Page(page, cards.size() > limit, store.companyNames(readable.companies(), ids));
  }

  private static Set<String> inDepartment(Set<String> readable, String organizationId) {
    return organizationId == null ? readable : readable.contains(organizationId) ? Set.of(organizationId) : Set.of();
  }

  private CustomerStore.Scopes readableScopes(Actor actor) {
    return new CustomerStore.Scopes(access.readableOrganizations(actor, Type.PERSON),
        access.readableOrganizations(actor, Type.COMPANY));
  }

  public List<CustomerCard> allReadable(Actor actor) {
    return store.search(readableScopes(actor), new CustomerStore.Search("", null, null, false), 0, 0);
  }

  @Override
  public List<CompanyMatch> matchCompanies(Actor actor, String query, int limit) {
    if (query == null || query.isBlank() || query.length() > 200)
      throw new IllegalArgumentException("请输入不超过 200 字的企业名称、别称或编号");
    var key = query.strip();
    var scope = access.readableOrganizations(actor, Type.COMPANY);
    var exactId = store.findActive(key).or(() -> store.findActiveByNumber(key))
        .filter(card -> card.type() == Type.COMPANY && card.enabled()
        && scope.contains(card.organizationId()));
    if (exactId.isPresent()) return List.of(companyMatch(exactId.get()));
    return store.matchCompanies(scope, key, limit).stream().map(CrmCustomers::companyMatch).toList();
  }

  @Override
  public Optional<CompanyMatch> suggestCompany(Actor actor, List<String> names, Set<String> organizations) {
    var scores = new CompanyNameSuggestion(names);
    if (scores.isEmpty()) return Optional.empty();
    var scope = access.readableOrganizations(actor, Type.COMPANY).stream().filter(organizations::contains).collect(Collectors.toSet());
    store.forEachCompanyName(scope, scores::consider);
    return scores.best();
  }

  private static CompanyMatch companyMatch(CustomerCard card) {
    return new CompanyMatch(card.id(), card.name(), card.aliases());
  }

  @Override
  public CustomerCard requireReadable(Actor actor, String customerId) {
    return store.findActive(customerId)
        .filter(card -> access.canRead(actor, card.organizationId(), card.type()))
        .orElseThrow(CustomerDirectory.Missing::new);
  }

  /** 访谈读取沿用现行客户可见范围和该类客户的维护岗位资格。 */
  public Map<String, String> maintainedCustomerNames(Actor actor, Set<String> ids) {
    if (ids.isEmpty()) return Map.of();
    record Scope(String org, Type type) {}
    var allowed = new HashMap<Scope, Boolean>();
    var names = new HashMap<String, String>();
    for (var customer : store.activeNames(ids)) {
      var scope = new Scope(customer.organizationId(), customer.type());
      if (allowed.computeIfAbsent(scope, key -> access.canRead(actor, key.org(), key.type())
          && access.canMaintain(actor, key.org(), key.type()))) names.put(customer.id(), customer.name());
    }
    return names;
  }

  public CustomerCard create(Actor actor, CustomerCard card) {
    return create(actor, card, null);
  }

  public CustomerCard create(Actor actor, CustomerCard card, String operationKey) {
    requireCreation(actor, card);
    if (operationKey != null) {
      var saved = store.findCreation(operationKey, actor.employeeId(), card);
      if (saved.isPresent()) return creationResult(actor, saved.get());
    }
    validateNewCard(actor, card);
    return creationResult(actor, store.insert(card, operationKey, actor.employeeId()));
  }

  void validateNewCard(Actor actor, CustomerCard card) {
    requireCreation(actor, card);
    validateDirectory(card, null);
    validateAffiliation(actor, card, null);
  }

  public CustomerCard committedCreation(Actor actor, CustomerCard card, String operationKey) {
    requireCreation(actor, card);
    if (operationKey == null) throw new IllegalStateException("缺少客户建档操作键");
    return creationResult(actor, store.findCreation(operationKey, actor.employeeId(), card)
        .orElseThrow(() -> new IllegalStateException("客户建档回执不存在")));
  }

  private void requireCreation(Actor actor, CustomerCard card) {
    access.requireMaintain(actor, card.organizationId(), card.type());
    if (card.version() != 0) throw new IllegalArgumentException("新建客户的版本必须为 0");
  }

  private CustomerCard creationResult(Actor actor, CustomerStore.Creation creation) {
    if (!creation.currentOrganizationId().equals(creation.saved().organizationId()))
      access.requireMaintain(actor, creation.currentOrganizationId(), creation.saved().type());
    return creation.saved();
  }

  public CustomerCard update(Actor actor, String customerId, CustomerCard card) {
    if (!Objects.equals(customerId, card.id())) throw new IllegalArgumentException("客户编号与路径不一致");
    var previous = forMaintenance(actor, customerId, card.version());
    if (card.type() != previous.type()) throw new IllegalArgumentException("已建档客户的类型不可修改");
    if (!previous.organizationId().equals(card.organizationId())) {
      access.requireMaintain(actor, card.organizationId(), card.type());
      requireUnlinked(customerId);
    }
    validateDirectory(card, previous);
    validateAffiliation(actor, card, previous);
    return store.update(card.preserveOmittedDetails(previous));
  }

  public void delete(Actor actor, String customerId, long version) {
    forMaintenance(actor, customerId, version);
    requireUnlinked(customerId);
    if (store.hasAffiliatedPeople(customerId)) throw new IllegalStateException("企业仍有关联自然人，请先调整归口");
    store.delete(customerId, version, clock.instant());
  }

  private CustomerCard forMaintenance(Actor actor, String id, long version) {
    if (version < 1) throw new IllegalArgumentException("请提供已保存客户的版本");
    var existing = requireReadable(actor, id);
    access.requireMaintain(actor, existing.organizationId(), existing.type());
    if (version != existing.version()) throw new IllegalStateException("客户资料已改变，请刷新后重试");
    return existing;
  }

  private void requireUnlinked(String id) {
    if (links.hasLinks(id)) throw new IllegalStateException("客户仍关联人员、跟进或合同，无法删除或变更负责部门");
  }

  private void validateDirectory(CustomerCard card, CustomerCard previous) {
    if (directory.findOrganization(card.organizationId()).isEmpty())
      throw new IllegalArgumentException("负责部门不存在");
    if (card.categoryId() != null
        && (previous == null || !card.categoryId().equals(previous.categoryId()))
        && !enabledCategory.test(card.type(), card.categoryId()))
      throw new IllegalArgumentException("分类不存在或已停用");
  }

  private CustomerCard requireCompany(Actor actor, String companyId) {
    var company = requireReadable(actor, companyId);
    if (company.type() != CustomerCard.Type.COMPANY)
      throw new IllegalArgumentException("归口对象须为企业客户");
    return company;
  }

  private void validateAffiliation(Actor actor, CustomerCard card, CustomerCard previous) {
    if (card.companyId() == null || previous != null && card.companyId().equals(previous.companyId())) return;
    if (!requireCompany(actor, card.companyId()).enabled())
      throw new IllegalStateException("该企业已停用，请选择启用的企业");
  }
}
