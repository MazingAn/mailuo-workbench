package mailuo.workbench.platform.workflow.port.out;

/** SOP 的持久运行位置。nextStep 从零起算，等待或退回时指向审批门。 */
public interface WorkflowRunStore {
  record Start(String runId, String employeeId, String sopId, int sopVersion,
               String requestFingerprint, String planFingerprint, int stepCount) {}

  record State(int nextStep, String status) {}

  final class InputConflict extends IllegalStateException {
    private final boolean firstStepCommitted;
    public InputConflict(boolean firstStepCommitted) {
      super("同一请求标识已用于不同内容");
      this.firstStepCommitted = firstStepCommitted;
    }
    public boolean firstStepCommitted() { return firstStepCommitted; }
  }

  State open(Start start);

  State advance(String runId, int expectedNext, String status);

  void fail(String runId, int expectedNext);

  void waiting(String runId, int expectedNext, String approvalId);

  /** 已写入权威审批决定后调用；历史审批可以没有对应的运行。 */
  void decided(String approvalId, boolean approved);
}
