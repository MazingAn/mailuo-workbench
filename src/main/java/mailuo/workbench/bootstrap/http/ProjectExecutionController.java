package mailuo.workbench.bootstrap.http;
import jakarta.servlet.http.HttpServletRequest;
import mailuo.workbench.business.projects.api.ProjectExecution.*;
import mailuo.workbench.business.projects.application.ExecuteProjects;
import mailuo.workbench.bootstrap.ops.WorkstationDirectoryWriter;
import mailuo.workbench.platform.identity.api.Identity;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import org.springframework.web.bind.annotation.*;
@RestController
@RequestMapping("/api/v1/projects/{id}/execution")
public final class ProjectExecutionController {
  private final ExecuteProjects execution;private final Identity identity;private final WorkstationDirectoryWriter writer;
  public ProjectExecutionController(ExecuteProjects execution,Identity identity,WorkstationDirectoryWriter writer){this.execution=execution;this.identity=identity;this.writer=writer;}
  @GetMapping public View open(HttpServletRequest r,@PathVariable String id){return execution.open(identity.currentActor(BearerSessionToken.from(r.getHeader("Authorization"))),id);}
  @PutMapping public View save(HttpServletRequest r,@PathVariable String id,@RequestBody Change input){return writer.call(()->execution.change(identity.currentActor(BearerSessionToken.from(r.getHeader("Authorization"))),id,input));}
}
