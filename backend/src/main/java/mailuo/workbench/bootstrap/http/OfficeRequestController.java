package mailuo.workbench.bootstrap.http;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import mailuo.workbench.business.office.api.OfficeRequest;
import mailuo.workbench.business.office.application.EmployeeOfficeRequests;
import mailuo.workbench.platform.approval.api.Approvals;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import mailuo.workbench.platform.identity.api.Identity;
import mailuo.workbench.platform.identity.api.ResourceAccess;
import org.springframework.web.bind.annotation.*;

@RestController
public final class OfficeRequestController {
  private final EmployeeOfficeRequests requests;
  private final Identity identity;
  private final Approvals approvals;
  private final ResourceAccess access;

  public OfficeRequestController(EmployeeOfficeRequests requests, Identity identity, Approvals approvals, ResourceAccess access) {
    this.requests = requests;
    this.identity = identity;
    this.approvals = approvals;
    this.access = access;
  }
  @GetMapping("/api/v1/approvals/{id}/office-receipt")
  public OfficeRequest.Receipt receipt(@PathVariable String id, HttpServletRequest request) throws IOException {
    var actor = identity.currentActor(BearerSessionToken.from(request.getHeader("Authorization")));
    return requests.receipt(ApprovalController.visible(actor, id, approvals, access));
  }
}
