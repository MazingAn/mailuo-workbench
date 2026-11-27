package mailuo.workbench.business.crm.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import mailuo.workbench.business.crm.api.CustomerContracts.ContractView;

/** version 仅用于替换人员关系，合同节点按读取时的合同登记生成。 */
public record CustomerGraph(long version, List<Node> nodes, List<Edge> edges) {
  public enum NodeType { PERSON, CUSTOMER, CONTRACT }
  public enum EdgeType { OWNER, COLLABORATOR, CONTRACT }
  public record Node(NodeType type, String id, String name,
      @JsonInclude(JsonInclude.Include.NON_NULL) Boolean availableForCustomer,
      @JsonInclude(JsonInclude.Include.NON_NULL) ContractView contract) {
    public Node(NodeType type, String id, String name, Boolean availableForCustomer) {
      this(type, id, name, availableForCustomer, null);
    }
  }
  public record Edge(EdgeType type, NodeType fromType, String fromId, NodeType toType, String toId) {}
  public record Person(String id, String name) {}

  public CustomerGraph {
    nodes = List.copyOf(nodes);
    edges = List.copyOf(edges);
  }
}
