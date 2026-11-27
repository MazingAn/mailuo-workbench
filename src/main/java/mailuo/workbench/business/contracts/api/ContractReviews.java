package mailuo.workbench.business.contracts.api;

import java.util.Optional;
import mailuo.workbench.platform.approval.api.Approvals;
import mailuo.workbench.platform.approval.api.ResourceReviews;
import mailuo.workbench.platform.approval.api.WorkItem;
import mailuo.workbench.platform.identity.api.Actor;

/** 合同用例在校验本合同、原件、标签和审核范围后调用，仅提交已冻结版本的引用。 */
public final class ContractReviews {
  private static final String DOMAIN = "contract";
  private final ResourceReviews reviews;

  public ContractReviews(ResourceReviews reviews) { this.reviews = reviews; }

  public Approvals.Request submit(Actor actor, String contractId, long revision, String organizationId) {
    return reviews.submit(actor, organizationId, new WorkItem.ResourceRef(DOMAIN, contractId, revision));
  }

  public Optional<Approvals.Request> find(String approvalId) {
    return reviews.findResourceReview(DOMAIN, approvalId);
  }

  public Approvals.Request decide(Actor reviewer, String approvalId, boolean approved, String reason) {
    return reviews.decideResourceReview(reviewer, DOMAIN, approvalId, approved, reason);
  }
}
