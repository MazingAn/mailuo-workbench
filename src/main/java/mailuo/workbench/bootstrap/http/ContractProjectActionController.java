package mailuo.workbench.bootstrap.http;

import jakarta.servlet.http.HttpServletRequest;
import mailuo.workbench.ai.conversation.api.ResourceContext.Ref;
import mailuo.workbench.ai.conversation.application.AgentConversations;
import mailuo.workbench.ai.conversation.application.ResourceContexts;
import mailuo.workbench.ai.conversation.domain.ActionDraft;
import mailuo.workbench.bootstrap.ops.WorkstationDirectoryWriter;
import mailuo.workbench.business.projects.api.ContractProjectAction.Choice;
import mailuo.workbench.business.projects.api.ContractProjectAction.Options;
import mailuo.workbench.business.projects.api.ContractProjectAction.Receipt;
import mailuo.workbench.business.projects.application.ContractProjectActions;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.Identity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/agent/conversations/{conversationId}/turns/{turnId}/contract-project")
public final class ContractProjectActionController {
  private final Identity identity;
  private final AgentConversations conversations;
  private final ResourceContexts resources;
  private final ContractProjectActions actions;
  private final WorkstationDirectoryWriter writer;

  public ContractProjectActionController(Identity identity, AgentConversations conversations, ResourceContexts resources,
      ContractProjectActions actions, WorkstationDirectoryWriter writer) {
    this.identity = identity;
    this.conversations = conversations;
    this.resources = resources;
    this.actions = actions;
    this.writer = writer;
  }

  @GetMapping public Options options(HttpServletRequest request, @PathVariable String conversationId, @PathVariable String turnId) {
    var actor = actor(request);
    return actions.options(actor, source(actor, conversationId, turnId), conversationId, turnId);
  }

  @PostMapping("/confirm") public Receipt confirm(HttpServletRequest request, @PathVariable String conversationId,
      @PathVariable String turnId, @RequestBody Choice choice) {
    return writer.call(() -> {
      var actor = actor(request);
      return actions.confirm(actor, source(actor, conversationId, turnId), conversationId, turnId, choice);
    });
  }

  private Actor actor(HttpServletRequest request) {
    return identity.currentActor(BearerSessionToken.from(request.getHeader("Authorization")));
  }

  private String source(Actor actor, String conversationId, String turnId) {
    var turn = conversations.get(actor.employeeId(), conversationId).actionTurn(turnId);
    if (turn == null) throw new AgentConversations.Missing();
    var draft = turn.actionDraft();
    if (draft == null || !ActionDraft.CONTRACT_PROJECT.equals(draft.kind())) throw new AgentConversations.Missing();
    var id = draft.fields().get("contractId");
    if (!turn.references().contains(new Ref("CONTRACT", id))
        || !resources.authorized(actor, turn.references()).containsAll(turn.references()))
      throw new AgentConversations.Missing();
    return id;
  }
}
