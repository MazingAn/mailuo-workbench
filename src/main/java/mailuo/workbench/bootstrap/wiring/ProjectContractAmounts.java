package mailuo.workbench.bootstrap.wiring;

import java.util.ArrayList;
import java.util.List;
import mailuo.workbench.ai.conversation.application.AgentConversations;
import mailuo.workbench.ai.conversation.application.PrepareTurn;
import mailuo.workbench.ai.conversation.application.PrepareTurn.Amount;
import mailuo.workbench.ai.conversation.application.PrepareTurn.Project;
import mailuo.workbench.ai.conversation.api.ResourceContext.*;
import mailuo.workbench.ai.conversation.port.out.ResourceProvider;
import mailuo.workbench.business.contracts.application.ContractManagement;
import mailuo.workbench.business.projects.api.ProjectReferences;
import mailuo.workbench.business.projects.application.Projects;
import mailuo.workbench.platform.identity.api.AccessDenied;
import mailuo.workbench.platform.identity.api.Actor;

/** Binds the amount and its historical reference to the current project link and financial grant. */
final class ProjectContractAmounts implements PrepareTurn.ContractAmounts, ResourceProvider {
  private final Projects projects;
  private final ContractManagement contracts;

  ProjectContractAmounts(Projects projects, ContractManagement contracts) {
    this.projects = projects;
    this.contracts = contracts;
  }

  @Override public List<Project> findProjects(Actor actor, String name) {
    var matches = new ArrayList<Project>();
    for (int offset = 0; ; ) {
      var page = projects.list(actor, null, offset, 100);
      for (var project : page.items()) {
        if (project.name().equalsIgnoreCase(name)) matches.add(new Project(project.id(), project.name()));
      }
      if (!page.hasMore()) return matches;
      offset = page.nextOffset();
    }
  }

  @Override public Amount read(Actor actor, String projectId, String contractId) {
    try {
      var project = projects.requireReadable(actor, projectId);
      if (contractId == null) {
        if (project.contracts().size() != 1) return null;
        contractId = project.contracts().getFirst().contractId();
      }
      String selectedId = contractId;
      if (project.contracts().stream().noneMatch(link -> link.contractId().equals(selectedId))) throw new AccessDenied();
      var item = contracts.item(actor, selectedId);
      var finance = contracts.finance(actor, selectedId);
      if (finance.amount() == null || finance.currency() == null || finance.amountSource() == null) return null;
      return new Amount(projectId, project.information().name(), selectedId, item.number(), finance.revision(),
          finance.amount(), finance.currency(), finance.amountSource());
    } catch (ProjectReferences.Missing | ContractManagement.Missing unavailable) {
      throw new AccessDenied();
    }
  }

  @Override public String kind() { return PrepareTurn.AMOUNT_SOURCE; }
  @Override public List<Label> search(Actor actor, String query, int limit) { return List.of(); }

  @Override public Summary resolve(Actor actor, String id) {
    int separator = id.indexOf(':');
    if (separator < 1 || separator == id.length() - 1) throw new AgentConversations.Missing();
    var amount = read(actor, id.substring(0, separator), id.substring(separator + 1));
    if (amount == null) throw new AgentConversations.Missing();
    var label = new Label(amount.reference(), amount.contractNumber(), amount.projectName(),
        List.of("合同金额"), amount.revision());
    return new Summary(label, "金额依据：" + amount.source());
  }
}
