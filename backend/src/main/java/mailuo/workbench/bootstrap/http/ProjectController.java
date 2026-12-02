package mailuo.workbench.bootstrap.http;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import mailuo.workbench.business.projects.api.ProjectFile.*;
import mailuo.workbench.business.projects.api.ProjectExecution.LinkedProgress;
import mailuo.workbench.business.projects.application.*;
import mailuo.workbench.bootstrap.ops.WorkstationDirectoryWriter;
import mailuo.workbench.platform.identity.api.*;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/projects")
public final class ProjectController {
  private final Projects projects;
  private final ProjectTemplates templates;
  private final ExecuteProjects execution;
  private final Identity identity;
  private final WorkstationDirectoryWriter writer;
  private final ProjectDesignWork design;
  public ProjectController(ProjectDesignWork design,Projects projects, ProjectTemplates templates, ExecuteProjects execution, Identity identity, WorkstationDirectoryWriter writer) {
    this.design=design; this.projects = projects; this.templates = templates; this.identity = identity; this.writer = writer;
    this.execution = execution;
  }
  private Actor actor(HttpServletRequest r) { return identity.currentActor(BearerSessionToken.from(r.getHeader("Authorization"))); }
  @GetMapping("/design-topics/recent") public List<mailuo.workbench.business.projects.api.ProjectDesign.RecentTopic> recentTopics(HttpServletRequest r) {
    return design.recentTopics(actor(r));
  }
  @GetMapping("/templates") public List<Template> templates(HttpServletRequest r) { actor(r); return templates.list(); }
  @GetMapping("/context") public Context context(HttpServletRequest r) { return projects.context(actor(r)); }
  @GetMapping("/by-contract/{contractId}/execution") public List<LinkedProgress> forContract(
      HttpServletRequest r, @PathVariable String contractId) { return execution.forContract(actor(r), contractId); }
  @GetMapping("/owners") public List<PersonOption> owners(HttpServletRequest r, @RequestParam String organizationId,
      @RequestParam(defaultValue = "") String q) { return projects.owners(actor(r), organizationId, q); }
  @GetMapping public Page list(HttpServletRequest r, @RequestParam(required = false) String organizationId,
      @RequestParam(defaultValue = "0") int offset, @RequestParam(defaultValue = "50") int limit) {
    return projects.list(actor(r), organizationId, offset, limit);
  }
  @GetMapping("/{id}") public View view(HttpServletRequest r, @PathVariable String id) { return projects.view(actor(r), id); }
  @PutMapping("/{id}") public View save(HttpServletRequest r, @PathVariable String id, @RequestBody Input input) {
    return writer.call(() -> projects.save(actor(r), id, input));
  }
  @GetMapping("/{id}/contract-candidates") public CandidatePage candidates(HttpServletRequest r, @PathVariable String id,
      @RequestParam(defaultValue = "0") int offset) { return projects.candidates(actor(r), id, offset); }
  @PutMapping("/{id}/contracts/{contractId}") public View confirm(HttpServletRequest r, @PathVariable String id,
      @PathVariable String contractId, @RequestBody Confirm input) {
    return writer.call(() -> projects.confirmContract(actor(r), id, contractId, input));
  }
  @DeleteMapping("/{id}/contracts/{contractId}") public View unlink(HttpServletRequest r, @PathVariable String id,
      @PathVariable String contractId, @RequestParam long version) {
    return writer.call(() -> projects.unlinkContract(actor(r), id, contractId, version));
  }
}
