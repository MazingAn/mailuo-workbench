package mailuo.workbench.platform.workflow.application;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.workflow.api.ComponentDefinition;
import mailuo.workbench.platform.workflow.api.SopDefinition;
import mailuo.workbench.platform.workflow.api.WorkUnit;
import org.junit.jupiter.api.Test;

class ComponentWorkflowsTests {
  private static final WorkUnit.Contract<String> TEXT = new WorkUnit.Contract<>("text.v1", String.class);
  private static final Actor EMPLOYEE = new Actor("employee-1");
  private final HashMap<SopDefinition.Step, ComponentDefinition> definitions = new HashMap<>();

  private static SopDefinition.Step reference(String id, int version) {
    return new SopDefinition.Step(id, version, SopDefinition.Kind.COMPONENT);
  }

  private ComponentDefinition component(String id, int version, List<SopDefinition.Step> steps) {
    var definition = new ComponentDefinition(id, version, id, TEXT.id(), TEXT.id(), steps);
    definitions.put(reference(id, version), definition);
    return definition;
  }

  private SequentialWorkflows engine(List<WorkUnit<?, ?>> units) {
    return new SequentialWorkflows(units, (id, version) -> Optional.ofNullable(definitions.get(reference(id, version))));
  }

  @Test
  void pinnedVersionIsReusableAndNested() throws IOException {
    var unit = WorkUnit.pure("append", 1, "追加", TEXT, TEXT, text -> text + "A");
    var original = new SopDefinition.Step("append", 1);
    var first = component("group", 1, List.of(original));
    component("group", 2, List.of(original, original));
    var outer = component("outer", 1, List.of(reference("group", 1), reference("group", 2)));
    var runner = engine(List.of(unit));
    runner.validate(first);
    runner.validate(outer);
    assertEquals("AAAA", runner.execute(new SopDefinition("sop", 1, "复用",
        List.of(reference("outer", 1), reference("group", 1))), EMPLOYEE, ""));
    assertEquals(SopDefinition.Kind.UNIT, new SopDefinition.Step("append", 1, null).kind());
  }

  @Test
  void rejectsMissingVersionsCyclesAndDeclaredContractMismatch() {
    var runner = engine(List.of(WorkUnit.pure("append", 1, "追加", TEXT, TEXT, value -> value)));
    var unit = new SopDefinition.Step("append", 1);
    var mismatch = new ComponentDefinition("bad", 1, "错误声明", TEXT.id(), "other", List.of(unit));
    assertThrows(IllegalArgumentException.class, () -> runner.validate(mismatch));
    var missing = component("absent", 1, List.of(reference("other", 4)));
    assertThrows(IllegalArgumentException.class, () -> runner.validate(missing));
    var cycle = component("first", 1, List.of(reference("second", 1)));
    component("second", 1, List.of(reference("first", 1)));
    assertThrows(IllegalArgumentException.class, () -> runner.validate(cycle));
  }

  @Test
  void pauseAndResumeUseTheExpandedIndexAndSkipTheCompletedPrefix() throws IOException {
    var calls = new ArrayList<String>();
    var start = new WorkUnit<>("start", 1, "接收", TEXT, TEXT, (context, text) -> {
      calls.add("start"); return text + "A";
    });
    var gate = WorkUnit.approval("gate", 1, "人工决定", TEXT, (context, checkpoint) -> {
      assertEquals(1, context.stepIndex());
      calls.add("gate"); return checkpoint;
    });
    var finish = WorkUnit.pure("finish", 1, "整理", TEXT, TEXT, text -> text + "B");
    var gateRef = new SopDefinition.Step("gate", 1);
    component("with-gate", 1, List.of(new SopDefinition.Step("start", 1), gateRef));
    var definition = new SopDefinition("sop", 1, "流程", List.of(reference("with-gate", 1), new SopDefinition.Step("finish", 1)));
    var runner = engine(List.of(start, gate, finish));
    assertEquals(List.of("start", "gate", "finish"), runner.plan(definition).stream().map(unit -> unit.id()).toList());
    assertTrue(calls.isEmpty());
    var checkpoint = runner.execute(definition, EMPLOYEE, "");
    assertEquals("A", checkpoint);
    assertEquals("AB", runner.resumeApproved(definition, 1, gateRef, checkpoint));
    assertEquals(List.of("start", "gate"), calls);
    assertThrows(IllegalStateException.class, () -> runner.resumeApproved(definition, 0, gateRef, checkpoint));
    assertThrows(IllegalArgumentException.class, () -> runner.validate(new SopDefinition("unsafe", 1, "不兼容",
        List.of(reference("with-gate", 1), new SopDefinition.Step("start", 1)))));
  }
}
