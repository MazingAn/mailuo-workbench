package mailuo.workbench.bootstrap.http;

import jakarta.servlet.http.HttpServletRequest;
import mailuo.workbench.bootstrap.ops.WorkstationDirectoryWriter;
import mailuo.workbench.business.projects.api.ProjectGovernance.*;
import mailuo.workbench.business.projects.application.GovernProjects;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import mailuo.workbench.platform.identity.api.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/projects/{id}/governance")
public final class ProjectGovernanceController {
  private final GovernProjects governance;
  private final Identity identity;
  private final WorkstationDirectoryWriter writer;

  public ProjectGovernanceController(GovernProjects governance, Identity identity, WorkstationDirectoryWriter writer) {
    this.governance = governance; this.identity = identity; this.writer = writer;
  }
  private Actor actor(HttpServletRequest request) {
    return identity.currentActor(BearerSessionToken.from(request.getHeader("Authorization")));
  }
  @GetMapping public View open(HttpServletRequest request, @PathVariable String id) {
    return governance.open(actor(request), id);
  }
  @PutMapping("/{itemId}") public Item save(HttpServletRequest request, @PathVariable String id,
                                            @PathVariable String itemId, @RequestBody Edit change) {
    return writer.call(() -> governance.save(actor(request), id, itemId, change));
  }
}
