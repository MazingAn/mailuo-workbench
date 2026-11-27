package mailuo.workbench.bootstrap.http;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import mailuo.workbench.ai.conversation.api.ConversationOrganization.*;
import mailuo.workbench.ai.conversation.application.OrganizeConversations;
import mailuo.workbench.bootstrap.ops.WorkstationDirectoryWriter;
import mailuo.workbench.platform.identity.api.*;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/agent/conversation-organization")
public final class ConversationOrganizationController {
  private final OrganizeConversations conversations;
  private final Identity identity;
  private final WorkstationDirectoryWriter writer;
  public ConversationOrganizationController(OrganizeConversations conversations, Identity identity, WorkstationDirectoryWriter writer) {
    this.conversations = conversations; this.identity = identity; this.writer = writer;
  }
  private Actor actor(HttpServletRequest r) { return identity.currentActor(BearerSessionToken.from(r.getHeader("Authorization"))); }
  @GetMapping public List<Entry> list(HttpServletRequest r, @RequestParam(defaultValue = "0") int offset,
      @RequestParam(defaultValue = "50") int limit) { return conversations.list(actor(r), offset, limit); }
  @GetMapping("/history") public HistoryPage history(HttpServletRequest r,
      @RequestParam(required = false) Kind kind, @RequestParam(defaultValue = "ACTIVE") State state,
      @RequestParam(required = false) String category, @RequestParam(required = false) String projectId,
      @RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "0") int offset,
      @RequestParam(defaultValue = "50") int limit) {
    return conversations.history(actor(r), kind, state, category, projectId, q, offset, limit);
  }
  @GetMapping("/{kind}/{id}") public Entry read(HttpServletRequest r, @PathVariable Kind kind, @PathVariable String id) {
    return conversations.read(actor(r), kind, id);
  }
  @PutMapping("/{kind}/{id}") public Entry change(HttpServletRequest r, @PathVariable Kind kind,
      @PathVariable String id, @RequestBody Change input) { return writer.call(() -> conversations.change(actor(r), kind, id, input)); }
  public record Start(java.time.Instant observedAt) {}
  @PostMapping("/{kind}/{id}/start") public Entry start(HttpServletRequest r, @PathVariable Kind kind, @PathVariable String id,
      @RequestBody(required = false) Start input) {
    return writer.call(() -> conversations.start(actor(r), kind, id, input == null ? null : input.observedAt()));
  }
  @PostMapping("/{kind}/{id}/activity") public Entry activity(HttpServletRequest r, @PathVariable Kind kind, @PathVariable String id) {
    return writer.call(() -> conversations.activity(actor(r), kind, id));
  }
}
