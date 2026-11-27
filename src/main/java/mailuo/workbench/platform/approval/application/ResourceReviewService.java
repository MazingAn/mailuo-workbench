package mailuo.workbench.platform.approval.application;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import mailuo.workbench.platform.approval.api.Approvals.Request;
import mailuo.workbench.platform.approval.api.Approvals.Status;
import mailuo.workbench.platform.approval.api.ResourceReviews;
import mailuo.workbench.platform.approval.api.WorkItem;
import mailuo.workbench.platform.approval.port.out.ApprovalStore;
import mailuo.workbench.platform.identity.api.Actor;

public final class ResourceReviewService implements ResourceReviews {
  private final ApprovalStore store;
  private final Clock clock;

  public ResourceReviewService(ApprovalStore store, Clock clock) {
    this.store = store;
    this.clock = clock;
  }

  @Override public Request submit(Actor submitter, String organizationId, WorkItem.ResourceRef ref) {
    if (organizationId == null || organizationId.isBlank()) throw new IllegalArgumentException("送审资源需要归属部门");
    var key = ref.domain() + "/" + ref.id() + "/" + ref.version();
    var item = new WorkItem(key, "资源版本核对", "请在所属业务内核对本次送审的版本", null, List.of(ref), null, null);
    var candidate = new Request(UUID.randomUUID().toString(), PROCESS, 1, 0, ApprovalUnits.REVIEW.unitId(),
        ApprovalUnits.REVIEW.version(), submitter.employeeId(), organizationId, Instant.ofEpochMilli(clock.millis()),
        item, Status.PENDING, null, null, null, null);
    var saved = store.insertOrGet(candidate);
    if (!saved.item().equals(item) || !organizationId.equals(saved.organizationId()))
      throw new IllegalStateException("同一送审版本的归属或来源不一致");
    return saved;
  }

  @Override public Optional<Request> findResourceReview(String domain, String id) {
    return store.find(id).filter(request -> PROCESS.equals(request.sopId()) && request.item().attachments().size() == 1
        && domain.equals(request.item().attachments().getFirst().domain()));
  }

  @Override public Request decideResourceReview(Actor reviewer, String domain, String id, boolean approve, String reason) {
    var request = findResourceReview(domain, id).orElseThrow(() -> new IllegalArgumentException("审批单不存在"));
    return ApprovalService.decide(store, clock, reviewer, request, approve, reason, approved -> null);
  }
}
