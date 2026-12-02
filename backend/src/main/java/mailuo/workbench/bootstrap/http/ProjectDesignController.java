package mailuo.workbench.bootstrap.http;

import jakarta.servlet.http.HttpServletRequest;
import mailuo.workbench.bootstrap.ops.WorkstationDirectoryWriter;
import mailuo.workbench.business.projects.api.ProjectDesign.*;
import mailuo.workbench.business.projects.application.ProjectDesignWork;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.Identity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/projects/{id}/design-work")
public final class ProjectDesignController {
  private final ProjectDesignWork work;
  private final Identity identity;
  private final WorkstationDirectoryWriter writer;
  public ProjectDesignController(ProjectDesignWork work, Identity identity, WorkstationDirectoryWriter writer) {
    this.work=work; this.identity=identity; this.writer=writer;
  }
  private Actor actor(HttpServletRequest req) {
    return identity.currentActor(BearerSessionToken.from(req.getHeader("Authorization")));
  }
  @GetMapping public View open(HttpServletRequest r,@PathVariable String id) {
    return work.open(actor(r),id);
  }
  @GetMapping("/topics/{mode}")
  public java.util.List<TopicTurn> topic(HttpServletRequest r,@PathVariable String id,@PathVariable String mode) {
    return work.topic(actor(r),id,mode);
  }
  @PutMapping("/topics/{mode}")
  public TopicTurn addTurn(HttpServletRequest r,@PathVariable String id,@PathVariable String mode,@RequestBody TopicEdit edit) {
    return writer.call(()->work.addTurn(actor(r),id,mode,edit));
  }
  @GetMapping("/documents/{version}")
  public Document revision(HttpServletRequest r,@PathVariable String id,@PathVariable long version) {
    return work.revision(actor(r),id,version);
  }
  @PutMapping("/document")
  public View save(HttpServletRequest r,@PathVariable String id,@RequestBody Edit change) {
    return writer.call(()->work.save(actor(r),id,change));
  }
  @GetMapping("/suggestions")
  public Suggestions suggestions(HttpServletRequest r,@PathVariable String id) {
    return work.suggestions(actor(r),id);
  }
  @PostMapping("/confirm")
  public View confirm(HttpServletRequest r,@PathVariable String id,@RequestBody Confirm change) {
    return writer.call(()->work.confirm(actor(r),id,change));
  }
  @PostMapping("/tasks/{taskId}/submit")
  public View submit(HttpServletRequest r,@PathVariable String id,@PathVariable String taskId,@RequestBody Submission change) {
    return writer.call(()->work.submit(actor(r),id,taskId,change));
  }
  @PostMapping("/tasks/{taskId}/review")
  public View review(HttpServletRequest r,@PathVariable String id,@PathVariable String taskId,@RequestBody Review change) {
    return writer.call(()->work.review(actor(r),id,taskId,change));
  }
}
