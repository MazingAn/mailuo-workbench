package mailuo.workbench.platform.approval.api;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.workflow.api.WorkUnit;

public interface Approvals {
  enum Status { PENDING, APPROVED, RETURNED }

  record Request(String id, String sopId, int sopVersion, int stepIndex, String unitId, int unitVersion,
      String submittedBy, String organizationId, Instant createdAt, WorkItem item, Status status,
      String decidedBy, Instant decidedAt, String reason, Object result) implements WorkUnit.WaitReceipt {
    public WorkUnit.Decision workflowDecision() {
      return switch (status) {
        case PENDING -> WorkUnit.Decision.PENDING;
        case APPROVED -> WorkUnit.Decision.APPROVED;
        case RETURNED -> WorkUnit.Decision.RETURNED;
      };
    }
  }

  record Approved(String approvalId, String approvedBy, Instant approvedAt, String reason, WorkItem item) {}
  record Handoff(String approvalId, String approvedBy, Instant approvedAt, String reason, String title, String goal,
      String annotation, String nextAgent, String prompt, List<WorkItem.ResourceRef> attachments, String sha256) {}

  final class SelfReview extends RuntimeException {
    public SelfReview() { super("提交人不能作出本人的审批决定"); }
  }

  Optional<Request> find(String id);
  Optional<Request> submission(String employeeId, String sopId, int version, String requestKey);
  List<Request> bySubmitter(String employeeId, int offset, int limit);
  List<Request> pending(Set<String> organizationIds, boolean all, String excludeSubmitter, int offset, int limit);
  Request decide(Actor reviewer, String id, boolean approve, String reason);
}
