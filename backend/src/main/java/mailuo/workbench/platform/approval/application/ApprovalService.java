package mailuo.workbench.platform.approval.application;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.BiConsumer;
import mailuo.workbench.platform.approval.api.Approvals;
import mailuo.workbench.platform.approval.api.ResourceReviews;
import mailuo.workbench.platform.approval.port.out.ApprovalStore;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.workflow.api.SopDefinition;
import mailuo.workbench.platform.workflow.api.SopDefinitions;
import mailuo.workbench.platform.workflow.api.Workflows;

public final class ApprovalService implements Approvals {
  private final ApprovalStore store;
  private final SopDefinitions definitions;
  private final Workflows workflows;
  private final Clock clock;
  private final BiConsumer<String, Boolean> recordDecision;

  public ApprovalService(ApprovalStore store, SopDefinitions definitions, Workflows workflows, Clock clock) {
    this(store, definitions, workflows, clock, (id, approved) -> {});
  }

  public ApprovalService(ApprovalStore store, SopDefinitions definitions, Workflows workflows, Clock clock,
      BiConsumer<String, Boolean> recordDecision) {
    this.store = store;
    this.definitions = definitions;
    this.workflows = workflows;
    this.clock = clock;
    this.recordDecision = recordDecision;
  }

  @Override public Optional<Request> find(String id) {
    return store.find(id).filter(request -> !ResourceReviews.PROCESS.equals(request.sopId()));
  }
  @Override public Optional<Request> submission(String employeeId, String sopId, int version, String requestKey) {
    if (ResourceReviews.PROCESS.equals(sopId)) return Optional.empty();
    return store.submission(employeeId, sopId, version, requestKey);
  }
  @Override public List<Request> bySubmitter(String employeeId, int offset, int limit) {
    page(offset, limit);
    return store.bySubmitter(employeeId, offset, limit);
  }
  @Override public List<Request> pending(Set<String> organizationIds, boolean all, String excludeSubmitter, int offset, int limit) {
    page(offset, limit);
    return store.pending(organizationIds, all, excludeSubmitter, offset, limit);
  }

  private static void page(int offset, int limit) {
    if (offset < 0 || limit < 1 || limit > 200) throw new IllegalArgumentException("分页偏移须非负，每页 1 至 200 项");
  }

  @Override public Request decide(Actor reviewer, String id, boolean approve, String reason) {
    var request = find(id).orElseThrow(() -> new IllegalArgumentException("审批单不存在"));
    var decided = decide(store, clock, reviewer, request, approve, reason, approved -> {
      var definition = definitions.find(request.sopId(), request.sopVersion())
          .orElseThrow(() -> new IllegalStateException("固定的 SOP 版本不存在"));
      return workflows.resumeApproved(definition, request.stepIndex(),
          new SopDefinition.Step(request.unitId(), request.unitVersion()), approved);
    });
    recordDecision.accept(decided.id(), decided.status() == Status.APPROVED);
    return decided;
  }

  static Request decide(ApprovalStore store, Clock clock, Actor reviewer, Request request, boolean approve, String reason,
      Function<Approved, Object> continuation) {
    if (reviewer.employeeId().equals(request.submittedBy())) throw new SelfReview();
    String note = reason == null || reason.isBlank() ? null : reason.strip();
    if (!approve && note == null) throw new IllegalArgumentException("退回时须填写原因");
    if (note != null && note.length() > 2000) throw new IllegalArgumentException("审批意见最多 2000 字符");
    var status = approve ? Status.APPROVED : Status.RETURNED;
    var at = Instant.ofEpochMilli(clock.millis());
    Object output = null;
    if (request.status() == Status.PENDING) {
      if (approve) output = continuation.apply(new Approved(request.id(), reviewer.employeeId(), at, note, request.item()));
      request = store.finishIfPending(request.id(), status, reviewer.employeeId(), at, note, output);
    }
    if (request.status() == status && reviewer.employeeId().equals(request.decidedBy())
        && Objects.equals(note, request.reason())) return request;
    throw new IllegalStateException("审批已有决定，请刷新查看结果");
  }
}
