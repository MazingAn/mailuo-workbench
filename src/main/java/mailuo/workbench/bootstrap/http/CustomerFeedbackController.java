package mailuo.workbench.bootstrap.http;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import mailuo.workbench.bootstrap.ops.WorkstationDirectoryWriter;
import mailuo.workbench.business.crm.api.CustomerFeedback.Category;
import mailuo.workbench.business.crm.api.CustomerFeedback.Dimension;
import mailuo.workbench.business.crm.api.CustomerFeedback.Draft;
import mailuo.workbench.business.crm.api.CustomerFeedback.Editor;
import mailuo.workbench.business.crm.api.CustomerFeedback.Entry;
import mailuo.workbench.business.crm.api.CustomerFeedback.Page;
import mailuo.workbench.business.crm.application.CustomerFeedbackService;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.Identity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/crm/customers/{personId}/feedback")
public final class CustomerFeedbackController {
  private final CustomerFeedbackService feedback;
  private final Identity identity;
  private final WorkstationDirectoryWriter writer;

  public CustomerFeedbackController(CustomerFeedbackService feedback, Identity identity, WorkstationDirectoryWriter writer) {
    this.feedback = feedback;
    this.identity = identity;
    this.writer = writer;
  }

  @GetMapping
  public Page list(@PathVariable String personId, @RequestParam(required = false) Category category,
      @RequestParam(defaultValue = "0") int offset, @RequestParam(defaultValue = "20") int limit,
      HttpServletRequest request) {
    return feedback.list(actor(request), personId, category, offset, limit);
  }

  @GetMapping("/dimensions")
  public List<Dimension> dimensions(@PathVariable String personId, HttpServletRequest request) {
    return feedback.dimensions(actor(request), personId);
  }

  @GetMapping("/editor")
  public Editor editor(@PathVariable String personId, @RequestParam(required = false) String entryId,
      HttpServletRequest request) {
    return feedback.editor(actor(request), personId, entryId);
  }

  @PutMapping
  public Entry save(@PathVariable String personId, @RequestBody Draft draft, HttpServletRequest request) {
    return writer.call(() -> feedback.save(actor(request), personId, draft));
  }

  private Actor actor(HttpServletRequest request) {
    return identity.currentActor(BearerSessionToken.from(request.getHeader("Authorization")));
  }
}
