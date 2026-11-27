package mailuo.workbench.business.crm.api;

import java.util.List;
import mailuo.workbench.platform.identity.api.Actor;

/** 市场员工只可读取本人在有效客户上的现行指派。 */
public interface MarketCustomerAccess {
  record Customer(String id, String name, CustomerGraph.EdgeType role, String organizationId, String organizationName) {}

  List<Customer> assigned(Actor actor, String query, int offset, int limit);
  Customer requireAssigned(Actor actor, String customerId);
}
