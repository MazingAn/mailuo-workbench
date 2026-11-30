package mailuo.workbench.bootstrap.http;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import mailuo.workbench.business.knowledge.api.ProjectMaterials.StageSource;
import mailuo.workbench.business.knowledge.application.ProjectMaterialsService;
import mailuo.workbench.business.projects.api.ProjectExecution.*;
import mailuo.workbench.business.projects.application.ExecuteProjects;
import mailuo.workbench.bootstrap.ops.WorkstationDirectoryWriter;
import mailuo.workbench.platform.identity.api.Identity;
import mailuo.workbench.platform.identity.api.AccessDenied;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import org.springframework.web.bind.annotation.*;
@RestController
@RequestMapping("/api/v1/projects/{id}/execution")
public final class ProjectExecutionController {
  private final ExecuteProjects execution;private final Identity identity;private final WorkstationDirectoryWriter writer;
  private final ProjectMaterialsService materials;
  private final mailuo.workbench.ai.modelgateway.application.ModelGateway models;
  public ProjectExecutionController(ExecuteProjects execution,Identity identity,WorkstationDirectoryWriter writer,
      ProjectMaterialsService materials,mailuo.workbench.ai.modelgateway.application.ModelGateway models) {
    this.execution=execution;this.identity=identity;this.writer=writer;this.materials=materials;this.models=models;
  }
  @PostMapping("/stages/{stepId}/coach-completions")
  public tools.jackson.databind.JsonNode coachCompletion(HttpServletRequest r,@PathVariable String id,@PathVariable String stepId,
      @RequestBody tools.jackson.databind.JsonNode request) {
    var token = BearerSessionToken.from(r.getHeader("Authorization"));
    var actor = identity.currentActor(token);
    execution.stageFacts(actor,id,stepId);
    var result = models.complete(actor,request,mailuo.workbench.ai.modelgateway.api.ModelAccounting.PersonalWork.PROJECT_STAGE);
    execution.stageFacts(identity.currentActor(token),id,stepId);
    return result;
  }
  public record CoachContext(StageFacts facts, boolean materialsReadable, List<StageSource> sources, String readerId) {}
  @GetMapping("/stages/{stepId}/coach-context")
  public CoachContext coachContext(HttpServletRequest r, @PathVariable String id, @PathVariable String stepId) {
    var actor = identity.currentActor(BearerSessionToken.from(r.getHeader("Authorization")));
    var facts = execution.stageFacts(actor, id, stepId);
    try {
      var step = facts.selectedStep();
      return new CoachContext(facts, true, materials.stageSources(actor, id, step.title(), step.evidence(), facts.relatedSections()), actor.employeeId());
    } catch (AccessDenied unavailable) {
      return new CoachContext(facts, false, List.of(), actor.employeeId());
    }
  }
  @GetMapping public View open(HttpServletRequest r,@PathVariable String id){return execution.open(identity.currentActor(BearerSessionToken.from(r.getHeader("Authorization"))),id);}
  @PostMapping("/stages/{stepId}/notes")
  public NoteReceipt appendNote(HttpServletRequest r, @PathVariable String id, @PathVariable String stepId, @RequestBody AppendNote input) {
    return writer.call(() -> execution.appendNote(identity.currentActor(BearerSessionToken.from(r.getHeader("Authorization"))), id, stepId, input));
  }
  public record NoteLookup(NoteReceipt receipt) {}
  @GetMapping("/stages/{stepId}/notes/{requestId}")
  public NoteLookup noteReceipt(HttpServletRequest r, @PathVariable String id, @PathVariable String stepId, @PathVariable String requestId) {
    var actor = identity.currentActor(BearerSessionToken.from(r.getHeader("Authorization")));
    return new NoteLookup(execution.noteReceipt(actor, id, stepId, requestId).orElse(null));
  }
  @PutMapping public View save(HttpServletRequest r,@PathVariable String id,@RequestBody Change input){return writer.call(()->execution.change(identity.currentActor(BearerSessionToken.from(r.getHeader("Authorization"))),id,input));}
}
