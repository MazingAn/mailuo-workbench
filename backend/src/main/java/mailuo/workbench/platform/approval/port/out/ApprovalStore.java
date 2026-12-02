package mailuo.workbench.platform.approval.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import mailuo.workbench.platform.approval.api.Approvals.Request;
import mailuo.workbench.platform.approval.api.Approvals.Status;

public interface ApprovalStore {
  Request insertOrGet(Request pending);
  Optional<Request> find(String id);
  Optional<Request> submission(String employeeId, String sopId, int version, String requestKey);
  List<Request> bySubmitter(String employeeId, int offset, int limit);
  List<Request> pending(Set<String> organizations, boolean all, String excludeSubmitter, int offset, int limit);
  Request finishIfPending(String id, Status status, String reviewer, Instant at, String reason, Object result);
}
