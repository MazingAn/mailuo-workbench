package mailuo.workbench.platform.workflow.application;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.workflow.api.ComponentDefinition;
import mailuo.workbench.platform.workflow.api.SopDefinition;
import mailuo.workbench.platform.workflow.api.WorkUnit;
import mailuo.workbench.platform.workflow.api.Workflows;

public final class SequentialWorkflows implements Workflows {
  private final Map<SopDefinition.Step, WorkUnit<?, ?>> registry;
  private final List<UnitInfo> units;
  private final BiFunction<String, Integer, Optional<ComponentDefinition>> findComponent;

  public SequentialWorkflows(List<WorkUnit<?, ?>> units) {
    this(units, (id, version) -> Optional.empty());
  }

  public SequentialWorkflows(List<WorkUnit<?, ?>> units, BiFunction<String, Integer, Optional<ComponentDefinition>> findComponent) {
    this.findComponent = findComponent;
    var registered = new HashMap<SopDefinition.Step, WorkUnit<?, ?>>();
    for (var unit : units) {
      var key = new SopDefinition.Step(unit.id(), unit.version());
      if (registered.putIfAbsent(key, unit) != null) {
        throw new IllegalArgumentException("重复工作单元：" + key);
      }
    }
    this.registry = Map.copyOf(registered);
    this.units = units.stream().map(SequentialWorkflows::info)
        .sorted(Comparator.comparing(UnitInfo::id).thenComparingInt(UnitInfo::version)).toList();
  }

  private static UnitInfo info(WorkUnit<?, ?> unit) {
    return new UnitInfo(unit.id(), unit.version(), unit.name(), unit.inputType().id(), unit.outputType().id());
  }

  @Override
  public List<UnitInfo> units() { return units; }

  @Override
  public void validate(SopDefinition definition) { resolveSteps(definition); }

  @Override
  public void validate(ComponentDefinition definition) { resolveSteps(definition); }

  @Override
  public List<UnitInfo> plan(ComponentDefinition definition) {
    return resolveSteps(definition).stream().map(SequentialWorkflows::info).toList();
  }

  @Override
  public List<UnitInfo> plan(SopDefinition definition) {
    return resolveSteps(definition).stream().map(SequentialWorkflows::info).toList();
  }

  private List<WorkUnit<?, ?>> resolveSteps(ComponentDefinition definition) {
    var plan = new Plan();
    var key = new SopDefinition.Step(definition.id(), definition.version(), SopDefinition.Kind.COMPONENT);
    plan.components.put(key, definition);
    plan.expandComponent(key);
    return plan.steps;
  }

  @Override
  public WorkUnit.Contract<?> inputOf(SopDefinition definition) {
    return resolveSteps(definition).getFirst().inputType();
  }

  private List<WorkUnit<?, ?>> resolveSteps(SopDefinition definition) {
    var plan = new Plan();
    plan.expand(definition.steps());
    return plan.steps;
  }

  private final class Plan {
    private final ArrayList<WorkUnit<?, ?>> steps = new ArrayList<>();
    private final HashMap<SopDefinition.Step, ComponentDefinition> components = new HashMap<>();
    private final HashSet<SopDefinition.Step> active = new HashSet<>();
    private boolean afterApproval;

    private void expand(List<SopDefinition.Step> references) {
      for (var key : references) {
        if (key.kind() == SopDefinition.Kind.COMPONENT) expandComponent(key);
        else appendUnit(key);
      }
    }

    private void expandComponent(SopDefinition.Step key) {
      if (!active.add(key)) throw new IllegalArgumentException("组件循环引用：" + key.unitId() + " v" + key.version());
      if (active.size() > 32) throw new IllegalArgumentException("组件嵌套最多 32 层");
      var definition = components.computeIfAbsent(key, ref -> findComponent.apply(ref.unitId(), ref.version())
          .orElseThrow(() -> new IllegalArgumentException("引用的组件版本未发布：" + ref)));
      int start = steps.size();
      expand(definition.steps());
      if (!steps.get(start).inputType().id().equals(definition.inputType())
          || !steps.getLast().outputType().id().equals(definition.outputType())) {
        throw new IllegalArgumentException("组件声明的输入输出与其步骤不符：" + key);
      }
      active.remove(key);
    }

    private void appendUnit(SopDefinition.Step key) {
      if (steps.size() >= 256) throw new IllegalArgumentException("展开后的工作单元最多 256 步");
      var unit = registry.get(key);
      if (unit == null) throw new IllegalArgumentException("SOP 引用未登记工作单元：" + key);
      if (!steps.isEmpty() && !steps.getLast().outputType().equals(unit.inputType())) {
        throw new IllegalArgumentException("SOP 步骤输入不兼容：" + unit.id());
      }
      if (afterApproval && !(unit.action() instanceof WorkUnit.Pure<?, ?>)) {
        throw new IllegalArgumentException("审批之后只支持已声明的纯计算工作单元：" + unit.id());
      }
      if (unit.action() instanceof WorkUnit.Approval<?, ?>) afterApproval = true;
      steps.add(unit);
    }
  }

  @Override
  public Object execute(SopDefinition definition, Actor actor, Object input) throws IOException {
    return runSteps(definition, actor, input, null, executionPlan(definition, input),
        (unit, context, value) -> unit.action() instanceof WorkUnit.Approval<?, ?>
            ? unit.pause(context, value) : unit.execute(context, value));
  }

  @FunctionalInterface
  interface StepExecution {
    Object apply(WorkUnit<?, ?> unit, WorkUnit.Context context, Object input) throws IOException;
  }

  static Object runSteps(SopDefinition definition, Actor actor, Object input, String runId,
      List<WorkUnit<?, ?>> steps, StepExecution execution) throws IOException {
    Object result = input;
    for (int index = 0; index < steps.size(); index++) {
      var unit = steps.get(index);
      var context = new WorkUnit.Context(actor, definition.id(), definition.version(), index, runId);
      result = execution.apply(unit, context, result);
      if (unit.action() instanceof WorkUnit.Approval<?, ?>) break;
    }
    return result;
  }

  List<WorkUnit<?, ?>> executionPlan(SopDefinition definition, Object input) {
    var steps = resolveSteps(definition);
    if (!steps.getFirst().inputType().type().isInstance(input))
      throw new IllegalArgumentException("SOP 输入类型不匹配");
    return steps;
  }

  void checkDurableActions() {
    for (var unit : registry.values()) {
      if (!(unit.action() instanceof WorkUnit.Pure<?, ?> || unit.action() instanceof WorkUnit.Approval<?, ?>
          || unit.action() instanceof WorkUnit.Recoverable<?, ?>))
        throw new IllegalStateException("工作单元须声明纯计算、审批或可恢复写入：" + unit.id() + " v" + unit.version());
    }
  }

  @Override
  public Object resumeApproved(SopDefinition definition, int stepIndex, SopDefinition.Step gate, Object checkpoint) {
    var steps = resolveSteps(definition);
    if (stepIndex < 0 || stepIndex >= steps.size() || gate.kind() != SopDefinition.Kind.UNIT
        || !gate.unitId().equals(steps.get(stepIndex).id()) || gate.version() != steps.get(stepIndex).version()
        || !(steps.get(stepIndex).action() instanceof WorkUnit.Approval<?, ?>)) {
      throw new IllegalStateException("固定版本的 SOP 与已保存的审批步骤不一致");
    }
    Object result = steps.get(stepIndex).outputType().type().cast(java.util.Objects.requireNonNull(checkpoint));
    for (int index = stepIndex + 1; index < steps.size(); index++) result = steps.get(index).compute(result);
    return result;
  }
}
