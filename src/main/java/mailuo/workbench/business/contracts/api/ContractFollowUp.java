package mailuo.workbench.business.contracts.api;

import java.util.List;

public final class ContractFollowUp {
  private ContractFollowUp() {}
  public enum Kind { DELIVERY, PAYMENT, STATUS, CLOSURE }
  public record TaskSummary(String taskId, String contractTitle, String nodeLabel, String plannedOn) {}
  public enum State { UPCOMING, DUE, OVERDUE, DATE_NEEDED, RECORDED, LATE, EVIDENCE_NEEDED, CLOSED, STOPPED }
  public record DeadlineChange(String originalOn, String recalculatedOn, String acceptanceOn,
                               String acceptanceEvidence, String clauseSource) {
    public DeadlineChange withoutAcceptanceEvidence() {
      return new DeadlineChange(originalOn, recalculatedOn, acceptanceOn, null, clauseSource);
    }
  }
  public record Node(String id, Kind kind, String label, String plannedOn, String actualOn, String source,
                     String actualSource, State state, String taskId, String assigneeStatus, boolean canEditActual,
                     String dueRule, String agreedOn, String expectedOn, DeadlineChange deadlineChange, String prerequisiteNodeId,
                     long version) {
    public Node(String id, Kind kind, String label, String plannedOn, String actualOn, String source,
        String actualSource, State state, String taskId, String assigneeStatus, boolean canEditActual, String dueRule) {
      this(id, kind, label, plannedOn, actualOn, source, actualSource, state, taskId, assigneeStatus, canEditActual,
          dueRule, plannedOn, null, null, null, 0);
    }
  }
  /** 已经由合同用例按岗位、标签及发布版本裁剪的本轮资料。 */
  public record Summary(String amount, String currency, String amountSource, String summary, String technicalExcerpt,
                        String technicalSource, String deliveryCycle, String signedOn, String fulfillmentStatus,
                        String partyA, String partyB, String ourSide, long revision) {}
  public record Plan(String contractId, String number, String title, List<Node> nodes, boolean canEditPlans, String referenceOn,
                     Summary contract) {
    public Plan(String contractId, String number, String title, List<Node> nodes, boolean canEditPlans, String referenceOn) {
      this(contractId, number, title, nodes, canEditPlans, referenceOn, null);
    }
    public Plan(String contractId, String number, String title, List<Node> nodes, boolean canEditPlans) {
      this(contractId, number, title, nodes, canEditPlans, null, null);
    }
  }
  private static String checkRequest(Long version, String requestId) {
    if (version != null && version < 0) throw new IllegalArgumentException("节点版本无效");
    return requestId == null ? null : ContractFile.text(requestId, 128);
  }
  public record Actual(String actualOn, String evidence, Long expectedVersion, String requestId) implements ContractFile.StrictInput {
    public Actual(String actualOn, String evidence) { this(actualOn, evidence, null, null); }
    public Actual {
      actualOn = ContractLifecycle.date(actualOn, "实际日期");
      if (actualOn == null) throw new IllegalArgumentException("请填写实际发生日期");
      evidence = ContractFile.text(evidence, 500);
      requestId = checkRequest(expectedVersion, requestId);
    }
  }
  public record Planned(String plannedOn, String evidence, Long expectedVersion, String requestId) implements ContractFile.StrictInput {
    public Planned(String plannedOn, String evidence) { this(plannedOn, evidence, null, null); }
    public Planned {
      plannedOn = ContractLifecycle.date(plannedOn, "计划日期");
      if (plannedOn == null) throw new IllegalArgumentException("请填写已确认的计划日期");
      evidence = ContractFile.text(evidence, 240);
      requestId = checkRequest(expectedVersion, requestId);
    }
  }
}
