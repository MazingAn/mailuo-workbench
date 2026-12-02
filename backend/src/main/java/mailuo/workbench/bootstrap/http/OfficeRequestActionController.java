package mailuo.workbench.bootstrap.http;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import mailuo.workbench.ai.conversation.application.AgentConversations;
import mailuo.workbench.ai.conversation.domain.ActionDraft;
import mailuo.workbench.bootstrap.ops.SopRunInputs;
import mailuo.workbench.bootstrap.ops.WorkstationDirectoryWriter;
import mailuo.workbench.business.office.api.OfficeRequest;
import mailuo.workbench.platform.approval.api.Approvals;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.Identity;
import mailuo.workbench.platform.workflow.api.SopDefinitions;
import mailuo.workbench.platform.workflow.api.Workflows;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.node.ObjectNode;

@RestController
@RequestMapping("/api/v1/agent/conversations/{conversationId}/turns/{turnId}/office-request")
public final class OfficeRequestActionController {
  public record Review(String source, Approvals.Request receipt) {}

  private final Identity identity;
  private final AgentConversations conversations;
  private final Approvals approvals;
  private final SopDefinitions definitions;
  private final Workflows workflows;
  private final SopRunInputs inputs;
  private final WorkstationDirectoryWriter writer;

  public OfficeRequestActionController(Identity identity, AgentConversations conversations, Approvals approvals,
      SopDefinitions definitions, Workflows workflows, SopRunInputs inputs, WorkstationDirectoryWriter writer) {
    this.identity = identity;
    this.conversations = conversations;
    this.approvals = approvals;
    this.definitions = definitions;
    this.workflows = workflows;
    this.inputs = inputs;
    this.writer = writer;
  }

  @GetMapping public Review review(HttpServletRequest request, @PathVariable String conversationId, @PathVariable String turnId) {
    var actor = actor(request);
    var binding = binding(actor, conversationId, turnId);
    return new Review(binding.source(), approvals.submission(actor.employeeId(), OfficeRequest.PROCESS, 1, binding.key()).orElse(null));
  }

  @PostMapping("/confirm") public Approvals.Request confirm(HttpServletRequest request, @PathVariable String conversationId,
      @PathVariable String turnId, @RequestBody ObjectNode body) {
    return writer.call(() -> {
      var actor = actor(request);
      var binding = binding(actor, conversationId, turnId);
      if (!body.path("confirmed").isBoolean() || !body.path("confirmed").asBoolean())
        throw new IllegalArgumentException("请先核对并确认本人申请");
      var definition = definitions.find(OfficeRequest.PROCESS, 1).orElseThrow(() -> new IllegalStateException("办公申请流程尚未发布"));
      var admission = inputs.admit(definition, workflows.inputOf(definition), actor, null);
      body.remove("confirmed");
      body.put("requestKey", binding.key());
      var input = admission.readJson(body);
      try {
        if (workflows.execute(definition, actor, input) instanceof Approvals.Request saved
            && saved.submittedBy().equals(actor.employeeId()) && saved.sopId().equals(OfficeRequest.PROCESS)
            && saved.item().requestKey().equals(binding.key())) return saved;
        throw new IllegalStateException("未收到与本次申请匹配的审批回执");
      } catch (IOException failure) {
        throw new UncheckedIOException(failure);
      }
    });
  }

  private Actor actor(HttpServletRequest request) {
    return identity.currentActor(BearerSessionToken.from(request.getHeader("Authorization")));
  }
  private record Binding(String key, String source) {}
  private Binding binding(Actor actor, String conversationId, String turnId) {
    var turn = conversations.get(actor.employeeId(), conversationId).actionTurn(turnId);
    if (turn == null || turn.actionDraft() == null || !ActionDraft.OFFICE_REQUEST.equals(turn.actionDraft().kind()))
      throw new AgentConversations.Missing();
    String key = UUID.nameUUIDFromBytes(("office-request\0" + actor.employeeId() + "\0" + conversationId + "\0" + turn.id())
        .getBytes(StandardCharsets.UTF_8)).toString();
    return new Binding(key, turn.actionDraft().fields().get("source"));
  }
}
