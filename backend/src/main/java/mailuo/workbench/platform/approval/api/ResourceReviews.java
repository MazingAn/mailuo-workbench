package mailuo.workbench.platform.approval.api;

import java.util.Optional;
import mailuo.workbench.platform.identity.api.Actor;

/** 由资源所属业务核实权限，审批组件固化送审版本并裁决一次。 */
public interface ResourceReviews {
  // 保留的内部流程标识。公开 SOP 的标识规则不接受斜杠。
  String PROCESS = "resource/review";

  Approvals.Request submit(Actor submitter, String organizationId, WorkItem.ResourceRef ref);

  Optional<Approvals.Request> findResourceReview(String domain, String approvalId);

  Approvals.Request decideResourceReview(Actor reviewer, String domain, String approvalId,
      boolean approved, String reason);
}
