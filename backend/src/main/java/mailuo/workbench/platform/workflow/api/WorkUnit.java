package mailuo.workbench.platform.workflow.api;

import java.io.IOException;
import java.util.Objects;
import mailuo.workbench.platform.identity.api.Actor;

public record WorkUnit<I, O>(String id, int version, String name, Contract<I> inputType,
                             Contract<O> outputType, Action<I, O> action) {
  public record Contract<T>(String id, Class<T> type) {
    public Contract {
      if (id == null || id.isBlank()) throw new IllegalArgumentException("缺少契约标识");
      Objects.requireNonNull(type);
    }
  }

  public record Context(Actor actor, String sopId, int sopVersion, int stepIndex, String runId) {
    public Context(Actor actor, String sopId, int sopVersion, int stepIndex) {
      this(actor, sopId, sopVersion, stepIndex, null);
    }
    public Context(Actor actor, String sopId, int sopVersion) { this(actor, sopId, sopVersion, 0); }
    public Context { Objects.requireNonNull(actor); }
    public String operationKey() { return runId == null ? null : runId + "/" + stepIndex; }
  }

  @FunctionalInterface
  public interface Action<I, O> {
    O apply(Context context, I input) throws IOException;
  }

  /** 写入须按节点操作键或稳定业务键幂等。恢复已确认步骤只读领域回执并复核当前权限。 */
  public record Recoverable<I, O>(Action<I, O> write, Action<I, O> readCommitted) implements Action<I, O> {
    public Recoverable {
      Objects.requireNonNull(write);
      Objects.requireNonNull(readCommitted);
    }
    @Override public O apply(Context context, I input) throws IOException { return write.apply(context, input); }
  }

  public static <I, O> WorkUnit<I, O> recoverable(String id, int version, String name, Contract<I> input,
      Contract<O> output, Action<I, O> write, Action<I, O> readCommitted) {
    return new WorkUnit<>(id, version, name, input, output, new Recoverable<>(write, readCommitted));
  }

  public O readCommitted(Context context, Object input) throws IOException {
    if (action instanceof Pure<?, ?>) return compute(input);
    var operation = (Recoverable<I, O>) action;
    return outputType.type().cast(Objects.requireNonNull(operation.readCommitted().apply(context, inputType.type().cast(input))));
  }

  @FunctionalInterface
  public interface Pure<I, O> extends Action<I, O> {
    O compute(I input);
    @Override default O apply(Context context, I input) { return compute(input); }
  }

  @FunctionalInterface
  public interface Approval<I, O> extends Action<I, O> {
    Object pause(Context context, I checkpoint) throws IOException;
    @Override default O apply(Context context, I input) {
      throw new IllegalStateException("审批单元需要持久化等待决定");
    }
  }

  public enum Decision { PENDING, APPROVED, RETURNED }
  public interface WaitReceipt {
    String id();
    Decision workflowDecision();
  }

  public static <T> WorkUnit<T, T> approval(String id, int version, String name, Contract<T> contract,
      Approval<T, T> approval) {
    return new WorkUnit<>(id, version, name, contract, contract, approval);
  }

  public static <I, O> WorkUnit<I, O> approval(String id, int version, String name, Contract<I> input,
      Contract<O> approvedOutput, Approval<I, O> approval) {
    return new WorkUnit<>(id, version, name, input, approvedOutput, approval);
  }

  public static <I, O> WorkUnit<I, O> pure(String id, int version, String name, Contract<I> input,
      Contract<O> output, Pure<I, O> action) {
    return new WorkUnit<>(id, version, name, input, output, action);
  }

  public Object pause(Context context, Object input) throws IOException {
    @SuppressWarnings("unchecked") var approval = (Approval<I, O>) action;
    return approval.pause(context, inputType.type().cast(input));
  }

  public O compute(Object input) {
    @SuppressWarnings("unchecked") var pure = (Pure<I, O>) action;
    return outputType.type().cast(Objects.requireNonNull(pure.compute(inputType.type().cast(input))));
  }

  public WorkUnit {
    if (id == null || id.isBlank() || version < 1 || name == null || name.isBlank()) {
      throw new IllegalArgumentException("工作单元需要标识、正整数版本和名称");
    }
    Objects.requireNonNull(inputType);
    Objects.requireNonNull(outputType);
    Objects.requireNonNull(action);
  }

  public O execute(Context context, Object input) throws IOException {
    return outputType.type().cast(Objects.requireNonNull(action.apply(context, inputType.type().cast(input))));
  }
}
