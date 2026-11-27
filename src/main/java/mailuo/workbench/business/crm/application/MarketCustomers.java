package mailuo.workbench.business.crm.application;

import java.util.List;
import java.util.stream.Collectors;
import mailuo.workbench.business.crm.api.CustomerDirectory;
import mailuo.workbench.business.crm.api.MarketCustomerAccess;
import mailuo.workbench.business.crm.port.out.CustomerRelationshipStore;
import mailuo.workbench.business.crm.port.out.CustomerRelationshipStore.AssignedCustomer;
import mailuo.workbench.business.crm.api.MarketPositions;
import mailuo.workbench.platform.directory.api.DirectoryQuery;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.ResourceAccess;
import mailuo.workbench.platform.identity.api.AccessDenied;

public final class MarketCustomers implements MarketCustomerAccess {
  private final CustomerRelationshipStore relationships;
  private final MarketPositions positions;
  private final DirectoryQuery directory;

  public MarketCustomers(CustomerRelationshipStore relationships, MarketPositions positions, DirectoryQuery directory) {
    this.relationships = relationships;
    this.positions = positions;
    this.directory = directory;
  }

  private void requireMarketPosition(Actor actor) {
    if (positions.currentPositions(actor).isEmpty()) throw new AccessDenied();
  }

  @Override public List<Customer> assigned(Actor actor, String query, int offset, int limit) {
    requireMarketPosition(actor);
    if (offset < 0 || offset > 1_000_000 || limit < 1 || limit > 100)
      throw new IllegalArgumentException("客户查询 offset 须为 0 至 1000000，limit 须为 1 至 100");
    if (query == null || query.length() > 200) throw new IllegalArgumentException("客户搜索词最长 200 个字符");
    return summaries(relationships.assignedTo(actor.employeeId(), null, query.strip(), offset, limit));
  }

  @Override public Customer requireAssigned(Actor actor, String customerId) {
    requireMarketPosition(actor);
    if (customerId == null || customerId.isBlank()) throw new CustomerDirectory.Missing();
    return summaries(relationships.assignedTo(actor.employeeId(), customerId, "", 0, 1)).stream()
        .findFirst().orElseThrow(CustomerDirectory.Missing::new);
  }

  private List<Customer> summaries(List<AssignedCustomer> page) {
    var names = directory.organizationNames(page.stream().map(AssignedCustomer::organizationId).collect(Collectors.toSet()));
    return page.stream().map(c -> new Customer(c.id(), c.name(), c.role(), c.organizationId(),
        names.getOrDefault(c.organizationId(), c.organizationId()))).toList();
  }
}
