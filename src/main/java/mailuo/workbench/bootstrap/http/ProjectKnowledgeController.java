package mailuo.workbench.bootstrap.http;

import jakarta.servlet.http.HttpServletRequest;
import mailuo.workbench.business.knowledge.api.KnowledgeFile.*;
import mailuo.workbench.business.knowledge.application.ProjectKnowledge;
import mailuo.workbench.bootstrap.ops.WorkstationDirectoryWriter;
import mailuo.workbench.platform.identity.api.*;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/projects")
public final class ProjectKnowledgeController {
  private final ProjectKnowledge knowledge;
  private final Identity identity;
  private final WorkstationDirectoryWriter writer;
  public ProjectKnowledgeController(ProjectKnowledge knowledge, Identity identity, WorkstationDirectoryWriter writer) {
    this.knowledge = knowledge; this.identity = identity; this.writer = writer;
  }
  private Actor actor(HttpServletRequest r) { return identity.currentActor(BearerSessionToken.from(r.getHeader("Authorization"))); }
  @GetMapping("/contract-archive-targets") public java.util.List<ArchiveTarget> archiveTargets(HttpServletRequest r,
      @RequestParam String contractId) { return knowledge.archiveTargets(actor(r), contractId); }
  @GetMapping("/{id}/knowledge-space") public Opened open(HttpServletRequest r, @PathVariable String id,
      @RequestParam(required = false) String archiveContract) {
    return writer.call(() -> knowledge.openForViewer(actor(r), id, archiveContract));
  }
  @PutMapping("/{id}/knowledge-space") public Space layout(HttpServletRequest r, @PathVariable String id, @RequestBody Layout input) {
    return knowledge.layout(actor(r), id, input);
  }
}
