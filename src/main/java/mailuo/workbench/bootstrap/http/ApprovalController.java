package mailuo.workbench.bootstrap.http;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import mailuo.workbench.bootstrap.ops.WorkstationDirectoryWriter;
import mailuo.workbench.platform.approval.api.Approvals;
import mailuo.workbench.platform.directory.port.out.DirectoryAdminStore;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import mailuo.workbench.platform.identity.api.*;
import mailuo.workbench.platform.identity.application.AccessControl;
import mailuo.workbench.platform.identity.api.AccessDenied;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1")
public final class ApprovalController {
  public enum Decision { APPROVE, RETURN }
  public record Choice(Decision decision, String reason) {}

  private static final String REVIEW = "approvals.review";
  private final Identity identity;
  private final ResourceAccess access;
  private final DirectoryAdminStore directory;
  private final Approvals approvals;
  private final WorkstationDirectoryWriter writer;

  public ApprovalController(Identity identity, ResourceAccess access, DirectoryAdminStore directory,
                            Approvals approvals, WorkstationDirectoryWriter writer) {
    this.identity = identity;
    this.access = access;
    this.directory = directory;
    this.approvals = approvals;
    this.writer = writer;
  }

  private Actor actor(HttpServletRequest request) {
    return identity.currentActor(BearerSessionToken.from(request.getHeader("Authorization")));
  }

  @GetMapping("/me/approvals")
  public List<Approvals.Request> mine(HttpServletRequest r, @RequestParam(defaultValue="0") int offset,
                                    @RequestParam(defaultValue="50") int limit) {
    return approvals.bySubmitter(actor(r).employeeId(), offset, limit);
  }

  @GetMapping("/approvals/inbox")
  public List<Approvals.Request> inbox(HttpServletRequest r, @RequestParam(defaultValue="0") int offset,
                                     @RequestParam(defaultValue="50") int limit) {
    Actor a = actor(r);
    if (!a.hasPermission(REVIEW)) throw new AccessDenied();
    boolean all = access.permits(a, REVIEW, null, null);
    Set<String> ids = all ? Set.of() : directory.allOrganizations().stream()
        .map(org -> org.id()).filter(id -> access.permits(a, REVIEW, id, null)).collect(Collectors.toSet());
    return approvals.pending(ids, all, a.employeeId(), offset, limit);
  }

  private static ResponseStatusException missing() {
    return new ResponseStatusException(HttpStatus.NOT_FOUND, "未找到可访问的审批事项");
  }

  @GetMapping("/approvals/{id}")
  public Approvals.Request detail(HttpServletRequest r, @PathVariable String id) {
    Actor a = actor(r);
    var request = approvals.find(id).orElseThrow(ApprovalController::missing);
    if (a.employeeId().equals(request.submittedBy())) return request;
    if (!access.permits(a, REVIEW, request.organizationId(), request.submittedBy())
        || (request.status() != Approvals.Status.PENDING && !a.employeeId().equals(request.decidedBy()))) throw missing();
    return request;
  }

  @PostMapping("/approvals/{id}/decision")
  public Approvals.Request decide(HttpServletRequest r, @PathVariable String id, @RequestBody Choice choice) {
    return writer.call(() -> {
      Actor a = actor(r);
      var request = approvals.find(id).orElseThrow(ApprovalController::missing);
      if (a.employeeId().equals(request.submittedBy())) throw new AccessDenied();
      if (!access.permits(a, REVIEW, request.organizationId(), request.submittedBy())) throw missing();
      if (choice.decision() == null) throw new IllegalArgumentException("请选择通过或退回");
      return approvals.decide(a, id, choice.decision() == Decision.APPROVE, choice.reason());
    });
  }
}
