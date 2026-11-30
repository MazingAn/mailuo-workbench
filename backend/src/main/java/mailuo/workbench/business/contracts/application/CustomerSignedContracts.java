package mailuo.workbench.business.contracts.application;

import java.time.LocalDate;
import java.util.List;
import mailuo.workbench.business.crm.api.CustomerCard;
import mailuo.workbench.business.crm.api.CustomerIdentityQuery;
import mailuo.workbench.platform.identity.api.AccessDenied;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.SharedBusinessReader;

/** 正式合同以登记客户 ID 归属。客户归口、联系人字段和账户可见范围每次读取时重新核对。 */
public final class CustomerSignedContracts {
  public enum Relation { DIRECT, AFFILIATED_COMPANY, COMPANY_CONTACT, REGISTERED_OR_AFFILIATED }
  public record Customer(String id, String number, String name, CustomerCard.Type type) {
    private static Customer of(CustomerCard card) { return new Customer(card.id(),card.customerNumber(),card.name(),card.type()); }
  }
  public record ScopeResult(Customer subject, Customer target, Relation relation, LatestSignedContracts.Result result, int registeredCount) {}
  private final CustomerIdentityQuery customers;
  private final LatestSignedContracts contracts;
  private final SharedBusinessReader employees;

  public CustomerSignedContracts(CustomerIdentityQuery customers, LatestSignedContracts contracts, SharedBusinessReader employees) {
    this.customers = customers;
    this.contracts = contracts;
    this.employees = employees;
  }

  public List<Customer> matches(Actor actor, String term) {
    requireEmployee(actor);
    return customers.exactIdentities(actor, term, 51).stream().map(Customer::of).toList();
  }

  public Customer identity(Actor actor, String customerId) {
    requireEmployee(actor);
    if (customerId == null || customerId.isBlank()) throw new IllegalArgumentException("请指定客户");
    return Customer.of(customers.requireReadable(actor, customerId));
  }

  public ScopeResult read(Actor actor, String customerId, Relation relation, boolean price, LocalDate fromInclusive, LocalDate throughInclusive) {
    return read(actor, customerId, relation, null, price, fromInclusive, throughInclusive);
  }

  public ScopeResult readBound(Actor actor, String customerId, Relation relation, String expectedTargetId,
      boolean price, LocalDate fromInclusive, LocalDate throughInclusive) {
    if (expectedTargetId == null || expectedTargetId.isBlank() || relation == Relation.REGISTERED_OR_AFFILIATED)
      throw new IllegalArgumentException("请指定上一轮已核对的登记客户和关系");
    return read(actor, customerId, relation, expectedTargetId, price, fromInclusive, throughInclusive);
  }

  private void requireEmployee(Actor actor) {
    if (!employees.activeEmployee(actor)) throw new AccessDenied();
  }

  private ScopeResult read(Actor actor, String customerId, Relation relation, String expectedTargetId,
      boolean price, LocalDate fromInclusive, LocalDate throughInclusive) {
    if (relation == null) throw new IllegalArgumentException("请指定合同查询关系");
    var subject = identity(actor, customerId);
    boolean automatic = relation == Relation.REGISTERED_OR_AFFILIATED;
    ScopeResult direct = null;
    if (automatic || relation == Relation.DIRECT) {
      direct = select(actor, subject, subject, Relation.DIRECT, expectedTargetId, price, fromInclusive, throughInclusive);
      if (!automatic || direct.registeredCount() > 0 || subject.type() != CustomerCard.Type.PERSON) return direct;
    }
    var company = customers.affiliatedCompany(actor, subject.id(), relation == Relation.COMPANY_CONTACT);
    if (company.isEmpty()) {
      if (expectedTargetId != null) throw new AccessDenied();
      return automatic ? direct : new ScopeResult(subject,null,relation,new LatestSignedContracts.Result(List.of(),0,0),0);
    }
    return select(actor, subject, Customer.of(company.get()), automatic ? Relation.AFFILIATED_COMPANY : relation,
        expectedTargetId, price, fromInclusive, throughInclusive);
  }

  private ScopeResult select(Actor actor, Customer subject, Customer target, Relation relation, String expectedTargetId,
      boolean price, LocalDate fromInclusive, LocalDate throughInclusive) {
    if (expectedTargetId != null && !target.id().equals(expectedTargetId)) throw new AccessDenied();
    var selection = contracts.select(actor, target.id(), price, fromInclusive, throughInclusive);
    return new ScopeResult(subject, target, relation, selection.result(), selection.registeredCount());
  }
}
