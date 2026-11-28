package mailuo.workbench.business.crm.application;

import static mailuo.workbench.business.crm.api.CustomerGraph.EdgeType.*;
import static mailuo.workbench.business.crm.api.CustomerGraph.NodeType.CUSTOMER;
import static mailuo.workbench.business.crm.api.CustomerGraph.NodeType.PERSON;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import mailuo.workbench.business.crm.api.CustomerContracts;
import mailuo.workbench.business.crm.api.CrmPositionAccess;
import mailuo.workbench.business.crm.api.CustomerAssignees;
import mailuo.workbench.business.crm.api.CustomerDirectory;
import mailuo.workbench.business.crm.api.CustomerGraph;
import mailuo.workbench.business.crm.api.CustomerGraph.*;
import mailuo.workbench.business.crm.api.MarketCustomerAccess;
import mailuo.workbench.business.crm.port.out.CustomerRelationshipStore;
import mailuo.workbench.business.crm.port.out.CustomerRelationshipStore.PersonEdge;
import mailuo.workbench.business.crm.api.CustomerCard;
import mailuo.workbench.platform.identity.api.Actor;

public final class CustomerRelationships {
  private final CustomerDirectory customers;
  private final CustomerRelationshipStore links;
  private final CustomerContracts contracts;
  private final CrmPositionAccess access;
  private final CustomerAssignees assignees;
  private final MarketCustomerAccess market;

  public CustomerRelationships(CustomerDirectory customers, CustomerRelationshipStore links,
      CustomerContracts contracts, CrmPositionAccess access, CustomerAssignees assignees, MarketCustomerAccess market) {
    this.customers = customers;
    this.links = links;
    this.contracts = contracts;
    this.access = access;
    this.assignees = assignees;
    this.market = market;
  }

  public CustomerGraph read(Actor actor, String id) {
    var customer = customers.requireReadable(actor, id);
    return graph(actor, id, customer.name(), customer.organizationId(), true);
  }

  public CustomerGraph readForConversation(Actor actor, String id, boolean includeContracts) {
    var customer = customers.requireReadable(actor, id);
    return graph(actor, id, customer.name(), customer.organizationId(), true, includeContracts ? contracts.forConversation(actor, id) : List.of());
  }

  public CustomerGraph readAssigned(Actor actor, String id) {
    var customer = market.requireAssigned(actor, id);
    return graph(actor, id, customer.name(), customer.organizationId(), false);
  }

  private CustomerGraph graph(Actor actor, String id, String name, String organizationId, boolean crmReader) {
    return graph(actor, id, name, organizationId, crmReader, contracts.forCustomer(actor, id, crmReader));
  }

  private CustomerGraph graph(Actor actor, String id, String name, String organizationId, boolean crmReader, List<CustomerContracts.Node> contractNodes) {
    var people = links.get(id);
    var staff = assignees.status(organizationId,
        people.edges().stream().map(PersonEdge::personId).toList());
    var nodes = new ArrayList<Node>();
    var edges = new ArrayList<Edge>();
    nodes.add(new Node(CUSTOMER, id, name, null));
    for (var edge : people.edges()) {
      var personId = edge.personId();
      var person = staff.get(personId);
      nodes.add(new Node(PERSON, personId, person == null ? personId : person.displayName(),
          crmReader ? person != null && person.available() : null));
      edges.add(new Edge(edge.type(), PERSON, personId, CUSTOMER, id));
    }
    for (var contract : contractNodes) {
      nodes.add(new Node(NodeType.CONTRACT, contract.id(), contract.title(), null, contract.contract()));
      edges.add(new Edge(CONTRACT, CUSTOMER, id, NodeType.CONTRACT, contract.id()));
    }
    return new CustomerGraph(people.version(), nodes, edges);
  }

  private CustomerCard forMaintenance(Actor actor, String id) {
    var customer = customers.requireReadable(actor, id);
    access.requireMaintain(actor, customer.organizationId(), customer.type());
    if (!customer.enabled()) throw new IllegalStateException("客户已停用，无法调整人员关系");
    return customer;
  }

  public CustomerGraph replace(Actor actor, String id, Long version, String ownerId,
      List<String> collaboratorIds) {
    var customer = forMaintenance(actor, id);
    if (version == null || version < 0 || collaboratorIds == null)
      throw new IllegalArgumentException("请提供当前关系版本和协作员工列表");
    var people = new ArrayList<PersonEdge>();
    if (ownerId != null) people.add(new PersonEdge(OWNER, ownerId));
    collaboratorIds.forEach(person -> people.add(new PersonEdge(COLLABORATOR, person)));
    var seen = new HashSet<String>();
    for (var edge : people) {
      String person = edge.personId();
      if (person == null || person.isBlank() || !seen.add(person))
        throw new IllegalArgumentException("负责人及协作员工须为不同的有效人员");
    }
    var staff = assignees.status(customer.organizationId(), seen);
    if (staff.size() != seen.size() || staff.values().stream().anyMatch(p -> !p.available()))
      throw new IllegalArgumentException("所选人员须在客户负责部门有效任职，或具备当前市场岗位职责，且可工作");
    links.replace(id, version, people);
    return graph(actor, id, customer.name(), customer.organizationId(), true);
  }

  public List<Person> assignees(Actor actor, String id, String query) {
    var customer = forMaintenance(actor, id);
    var q = query == null ? "" : query.strip();
    if (q.length() > 200) throw new IllegalArgumentException("人员关键词过长");
    return assignees.candidates(customer.organizationId(), q).stream()
        .map(p -> new Person(p.id(), p.displayName())).toList();
  }
}
