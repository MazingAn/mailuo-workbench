package mailuo.workbench.bootstrap.ops;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import mailuo.workbench.platform.approval.api.Approvals;
import mailuo.workbench.platform.directory.port.out.DirectoryAdminStore;
import mailuo.workbench.platform.identity.api.AccessDenied;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.ResourceAccess;
import org.springframework.stereotype.Service;

@Service
public final class ApprovalInbox {
  private final Approvals approvals;
  private final ResourceAccess access;
  private final DirectoryAdminStore directory;

  public ApprovalInbox(Approvals approvals, ResourceAccess access, DirectoryAdminStore directory) {
    this.approvals = approvals;
    this.access = access;
    this.directory = directory;
  }

  public List<Approvals.Request> pending(Actor actor, int offset, int limit) {
    String permission = "approvals.review";
    if (!actor.hasPermission(permission)) throw new AccessDenied();
    boolean all = access.permits(actor, permission, null, null);
    Set<String> organizations = all ? Set.of() : directory.allOrganizations().stream()
        .map(org -> org.id()).filter(id -> access.permits(actor, permission, id, null)).collect(Collectors.toSet());
    return approvals.pending(organizations, all, actor.employeeId(), offset, limit);
  }
}
