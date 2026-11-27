package mailuo.workbench.bootstrap.http;

import jakarta.servlet.http.HttpServletRequest;
import mailuo.workbench.business.knowledge.api.KnowledgeFile.*;
import mailuo.workbench.business.knowledge.application.ProjectKnowledge;
import mailuo.workbench.bootstrap.ops.WorkstationDirectoryWriter;
import mailuo.workbench.platform.identity.api.*;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/projects/{id}/knowledge-space")
public final class ProjectKnowledgeController {
  private final ProjectKnowledge knowledge;
  private final Identity identity;
  private final WorkstationDirectoryWriter writer;
  public ProjectKnowledgeController(ProjectKnowledge knowledge, Identity identity, WorkstationDirectoryWriter writer) {
    this.knowledge = knowledge; this.identity = identity; this.writer = writer;
  }
  private Actor actor(HttpServletRequest r) { return identity.currentActor(BearerSessionToken.from(r.getHeader("Authorization"))); }
  @GetMapping public Space open(HttpServletRequest r, @PathVariable String id) { return writer.call(() -> knowledge.open(actor(r), id)); }
  @PutMapping public Space layout(HttpServletRequest r, @PathVariable String id, @RequestBody Layout input) {
    return knowledge.layout(actor(r), id, input);
  }
}
