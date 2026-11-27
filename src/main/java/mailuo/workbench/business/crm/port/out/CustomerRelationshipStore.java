package mailuo.workbench.business.crm.port.out;

import java.util.List;
import mailuo.workbench.business.crm.api.CustomerGraph.EdgeType;

public interface CustomerRelationshipStore {
  record PersonEdge(EdgeType type, String personId) {
    public PersonEdge {
      if (type != EdgeType.OWNER && type != EdgeType.COLLABORATOR)
        throw new IllegalArgumentException("人员边类型无效");
    }
  }
  record People(long version, List<PersonEdge> edges) {
    public People { edges = List.copyOf(edges); }
  }
  record AssignedCustomer(String id, String name, EdgeType role, String organizationId) {}

  People get(String customerId);
  List<AssignedCustomer> assignedTo(String personId, String exactCustomerId, String query, int offset, int limit);
  void replace(String customerId, long expected, List<PersonEdge> people);
  boolean hasPeople(String customerId);
}
