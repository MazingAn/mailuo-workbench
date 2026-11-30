package mailuo.workbench.platform.workflow.application;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Predicate;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.workflow.api.SopDefinition;
import mailuo.workbench.platform.workflow.api.WorkUnit;
import mailuo.workbench.platform.workflow.api.Workflows;
import mailuo.workbench.platform.workflow.port.out.WorkflowRunStore;
import tools.jackson.databind.json.JsonMapper;

/** 单体工作站的逻辑事务切面。进度在 Mongo，业务回执和读取授权留在各自的领域。 */
public final class WorkflowTransactions {
  private final WorkflowRunStore runs;
  private final BiFunction<WorkUnit.Contract<?>, Object, String> requestKey;
  private final BiFunction<WorkUnit.Contract<?>, Object, Object> fingerprintInput;
  private final JsonMapper json;
  private final Function<String, WorkUnit.WaitReceipt> approvalLookup;
  private final Predicate<WorkUnit.Contract<?>> usesBusinessIdentity;

  public WorkflowTransactions(WorkflowRunStore runs, BiFunction<WorkUnit.Contract<?>, Object, String> requestKey,
      BiFunction<WorkUnit.Contract<?>, Object, Object> fingerprintInput, JsonMapper json,
      Function<String, WorkUnit.WaitReceipt> approvalLookup) {
    this(runs, requestKey, fingerprintInput, json, approvalLookup, contract -> false);
  }

  public WorkflowTransactions(WorkflowRunStore runs, BiFunction<WorkUnit.Contract<?>, Object, String> requestKey,
      BiFunction<WorkUnit.Contract<?>, Object, Object> fingerprintInput, JsonMapper json,
      Function<String, WorkUnit.WaitReceipt> approvalLookup, Predicate<WorkUnit.Contract<?>> usesBusinessIdentity) {
    this.runs = runs;
    this.requestKey = requestKey;
    this.fingerprintInput = fingerprintInput;
    this.json = json;
    this.approvalLookup = approvalLookup;
    this.usesBusinessIdentity = usesBusinessIdentity;
  }

  public Workflows advise(SequentialWorkflows engine) {
    engine.checkDurableActions();
    return new Workflows() {
      @Override public List<UnitInfo> units() { return engine.units(); }
      @Override public void validate(SopDefinition definition) { engine.validate(definition); }
      @Override public void validate(mailuo.workbench.platform.workflow.api.ComponentDefinition definition) { engine.validate(definition); }
      @Override public List<UnitInfo> plan(SopDefinition definition) { return engine.plan(definition); }
      @Override public List<UnitInfo> plan(mailuo.workbench.platform.workflow.api.ComponentDefinition definition) { return engine.plan(definition); }
      @Override public WorkUnit.Contract<?> inputOf(SopDefinition definition) { return engine.inputOf(definition); }
      @Override public Object resumeApproved(SopDefinition definition, int index, SopDefinition.Step gate, Object checkpoint) {
        return engine.resumeApproved(definition, index, gate, checkpoint);
      }
      @Override public Object execute(SopDefinition definition, Actor actor, Object input) throws IOException {
        return WorkflowTransactions.this.execute(definition, actor, input, engine.executionPlan(definition, input));
      }
    };
  }

  private Object execute(SopDefinition definition, Actor actor, Object input, List<WorkUnit<?, ?>> steps)
      throws IOException {
    var contract = steps.getFirst().inputType();
    String key = requestKey.apply(contract, input);
    if (key == null || key.isBlank() || key.length() > 512 || key.chars().anyMatch(Character::isISOControl))
      throw new IllegalArgumentException("办理需要有效的请求标识");
    String fingerprint = digest(fingerprintInput.apply(contract, input));
    // 只有业务编号的旧表单允许纠正尚未受理的申请；同一业务对象仍由领域唯一键保护。
    var request = usesBusinessIdentity.test(contract) ? List.of(key, fingerprint) : List.of(key);
    String runId = digest(List.of(actor.employeeId(), definition.id(), definition.version(), request));
    var plan = steps.stream().map(u -> List.of(u.id(), u.version(), u.inputType().id(), u.outputType().id(),
        u.action() instanceof WorkUnit.Approval<?, ?> ? "approval" :
            u.action() instanceof WorkUnit.Pure<?, ?> ? "pure" : "write")).toList();
    var start = new WorkflowRunStore.Start(runId, actor.employeeId(), definition.id(), definition.version(),
        fingerprint, digest(plan), steps.size());
    WorkflowRunStore.State state;
    try {
      state = runs.open(start);
    } catch (WorkflowRunStore.InputConflict mismatch) {
      // 已经办成的请求由领域先核验当前可见性，并保留其既有冲突语义。
      var first = steps.getFirst();
      if (mismatch.firstStepCommitted() && first.action() instanceof WorkUnit.Recoverable<?, ?>)
        first.readCommitted(new WorkUnit.Context(actor, definition.id(), definition.version(), 0, runId), input);
      throw mismatch;
    }
    var progress = new StepProgress(state, steps.size());
    return SequentialWorkflows.runSteps(definition, actor, input, runId, steps, progress::execute);
  }

  private final class StepProgress {
    private WorkflowRunStore.State state;
    private final int stepCount;

    StepProgress(WorkflowRunStore.State state, int stepCount) {
      this.state = state;
      this.stepCount = stepCount;
    }

    Object execute(WorkUnit<?, ?> unit, WorkUnit.Context context, Object input) throws IOException {
      int index = context.stepIndex();
      boolean gate = unit.action() instanceof WorkUnit.Approval<?, ?>;
      if (!gate && index < state.nextStep()) return unit.readCommitted(context, input);
      try {
        if (gate) return pause(unit, context, input);
        Object result = unit.execute(context, input);
        state = runs.advance(context.runId(), index, index + 1 == stepCount ? "COMPLETED" : "RUNNING");
        return result;
      } catch (RuntimeException | IOException failure) {
        recordFailure(context.runId(), index, failure);
        throw failure;
      }
    }
  }

  private WorkUnit.WaitReceipt pause(WorkUnit<?, ?> unit, WorkUnit.Context context, Object input) throws IOException {
    if (!(unit.pause(context, input) instanceof WorkUnit.WaitReceipt receipt))
      throw new IllegalStateException("审批单元应返回持久化审批回执");
    runs.waiting(context.runId(), context.stepIndex(), receipt.id());
    // 决定可能在创建审批单与关联运行这两次写入之间生效。
    var current = approvalLookup.apply(receipt.id());
    if (current == null) throw new IllegalStateException("无法读取已登记的审批单");
    if (current.workflowDecision() != WorkUnit.Decision.PENDING)
      runs.decided(current.id(), current.workflowDecision() == WorkUnit.Decision.APPROVED);
    return current;
  }

  private void recordFailure(String runId, int index, Exception failure) {
    try { runs.fail(runId, index); }
    catch (RuntimeException unavailable) { failure.addSuppressed(unavailable); }
  }

  private String digest(Object value) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(value)));
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException(impossible);
    }
  }
}
