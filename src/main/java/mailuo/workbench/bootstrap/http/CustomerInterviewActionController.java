package mailuo.workbench.bootstrap.http;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import mailuo.workbench.bootstrap.ops.CustomerInterviewActions;
import mailuo.workbench.bootstrap.ops.CustomerInterviewActions.Form;
import mailuo.workbench.bootstrap.ops.CustomerInterviewActions.Receipt;
import mailuo.workbench.bootstrap.ops.WorkstationDirectoryWriter;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.Identity;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/crm")
public final class CustomerInterviewActionController {
  private final CustomerInterviewActions actions;
  private final Identity identity;
  private final WorkstationDirectoryWriter writer;

  public CustomerInterviewActionController(CustomerInterviewActions actions, Identity identity, WorkstationDirectoryWriter writer) {
    this.actions = actions;
    this.identity = identity;
    this.writer = writer;
  }

  private Actor actor(HttpServletRequest request) {
    return identity.currentActor(BearerSessionToken.from(request.getHeader("Authorization")));
  }

  @PostMapping("/customers/{customerId}/interview-actions/confirm")
  public Receipt confirm(@PathVariable String customerId, @RequestBody Form form, HttpServletRequest request) {
    return writer.call(() -> actions.confirm(actor(request), customerId, form));
  }

  @GetMapping("/customers/{customerId}/interview-actions/{requestId}")
  public ResponseEntity<Receipt> saved(@PathVariable String customerId, @PathVariable String requestId, HttpServletRequest request) {
    return writer.call(() -> actions.saved(actor(request), customerId, requestId)
        .map(ResponseEntity::ok).orElseGet(() -> ResponseEntity.noContent().build()));
  }

  public record SourceRequest(List<String> taskIds) {}

  @GetMapping("/customers/{customerId}/follow-ups/{interviewId}/receipt")
  public ResponseEntity<Receipt> forInterview(@PathVariable String customerId, @PathVariable String interviewId, HttpServletRequest request) {
    return writer.call(() -> actions.forInterview(actor(request), customerId, interviewId)
        .map(ResponseEntity::ok).orElseGet(() -> ResponseEntity.noContent().build()));
  }

  @PostMapping("/interview-actions/task-sources")
  public List<CustomerInterviewActions.TaskSource> taskSources(@RequestBody SourceRequest input, HttpServletRequest request) {
    return writer.call(() -> actions.taskSources(actor(request), input.taskIds()));
  }
}
