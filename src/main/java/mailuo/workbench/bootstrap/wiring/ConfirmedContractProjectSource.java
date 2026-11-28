package mailuo.workbench.bootstrap.wiring;

import java.util.List;
import mailuo.workbench.ai.conversation.api.ResourceContext.*;
import mailuo.workbench.ai.conversation.application.AgentConversations;
import mailuo.workbench.ai.conversation.application.ContractProjectRequest;
import mailuo.workbench.ai.conversation.port.out.ResourceProvider;
import mailuo.workbench.business.projects.application.ContractProjectActions;
import mailuo.workbench.business.projects.application.ExecuteProjects;
import mailuo.workbench.business.projects.api.ProjectReferences;
import mailuo.workbench.platform.identity.api.Actor;
import org.springframework.stereotype.Component;

/** Reopens the employee's saved action and follows only the project recorded by that operation. */
@Component
final class ConfirmedContractProjectSource implements ResourceProvider {
  private final AgentConversations conversations;
  private final ContractProjectActions actions;
  private final ExecuteProjects projects;
  ConfirmedContractProjectSource(AgentConversations conversations, ContractProjectActions actions, ExecuteProjects projects) {
    this.conversations = conversations;
    this.actions = actions;
    this.projects = projects;
  }
  @Override public String kind() { return ContractProjectRequest.RECEIPT; }
  @Override public List<Label> search(Actor actor, String query, int limit) { return List.of(); }
  @Override public Summary resolve(Actor actor, String id) {
    var keys = id.split(":", -1);
    if (keys.length != 2) throw new AgentConversations.Missing();
    var conversation = conversations.get(actor.employeeId(), keys[0]);
    var turn = conversation.actionTurn(keys[1]);
    if (turn == null) throw new AgentConversations.Missing();
    var draft = turn.actionDraft();
    if (draft == null || !draft.kind().equals("CONTRACT_PROJECT")) throw new AgentConversations.Missing();
    var contractId = draft.fields().get("contractId");
    if (!turn.references().contains(new Ref("CONTRACT", contractId))) throw new AgentConversations.Missing();
    try {
      var target = actions.confirmedProject(actor, contractId, keys[0], keys[1]);
      if (target.isEmpty()) return new Summary(new Label(new Ref(kind(), id), "合同项目办理", "本次办理尚无可核对的项目", List.of(), 1),
          "这次办理还没有可核对的已确认项目。请打开本轮关联卡，核对并确认项目。");
      var fact = projects.confirmedProgressForConversation(actor, contractId).stream()
          .filter(p -> p.projectId().equals(target.get())).findFirst().orElseThrow(AgentConversations.Missing::new);
      return new Summary(new Label(new Ref(kind(), id), "已关联项目 · " + fact.name(), fact.projectId(), List.of("项目执行"), 1),
          "本次为《" + draft.fields().get("contractTitle") + "》确认关联的项目是" + ContractRegisterAnswerSource.describeProgress(fact));
    } catch (ProjectReferences.Missing hidden) {
      throw new AgentConversations.Missing();
    }
  }
}
