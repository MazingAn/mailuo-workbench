package mailuo.workbench.platform.workflow.application;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.workflow.api.SopDefinition;
import mailuo.workbench.platform.workflow.api.WorkUnit;
import org.junit.jupiter.api.Test;

class SequentialWorkflowsTests {
  private static final WorkUnit.Contract<String> TEXT = new WorkUnit.Contract<>("text", String.class);
  private static final Actor EMPLOYEE = new Actor("employee-1");

  @Test
  void pinsVersionAndPassesTheVerifiedActorAndPriorOutput() throws IOException {
    var source = new WorkUnit<>("source", 2, "输入", TEXT, TEXT, (context, text) -> {
      assertSame(EMPLOYEE, context.actor());
      assertEquals("demo", context.sopId());
      assertEquals(3, context.sopVersion());
      return text + "A";
    });
    var finish = new WorkUnit<>("finish", 1, "输出", TEXT, TEXT, (context, text) -> text + "B");
    var runner = new SequentialWorkflows(List.of(finish, source));
    var steps = new ArrayList<>(List.of(new SopDefinition.Step("source", 2), new SopDefinition.Step("finish", 1)));
    var sop = new SopDefinition("demo", 3, "样例", steps);
    steps.clear();
    assertEquals("AB", runner.execute(sop, EMPLOYEE, ""));
    assertEquals("text", runner.units().getFirst().inputType());
    assertThrows(IllegalArgumentException.class, () -> runner.validate(new SopDefinition("demo", 1,
        "旧版", List.of(new SopDefinition.Step("source", 1)))));
  }

  @Test
  void rejectsIncompatibleContractsBeforeStartingAndStopsAtFailure() {
    var calls = new ArrayList<String>();
    var failing = new WorkUnit<>("first", 1, "输入", TEXT, TEXT, (context, text) -> {
      calls.add("first");
      throw new IOException("读取中断");
    });
    var next = new WorkUnit<>("next", 1, "输出", TEXT, TEXT, (context, text) -> {
      calls.add("next");
      return text;
    });
    var other = new WorkUnit<>("other", 1, "不同契约", new WorkUnit.Contract<>("other", String.class),
        TEXT, (context, text) -> text);
    var runner = new SequentialWorkflows(List.of(failing, next, other));
    var first = new SopDefinition.Step("first", 1);
    assertThrows(IllegalArgumentException.class, () -> runner.execute(new SopDefinition("demo", 1, "输入",
        List.of(first, new SopDefinition.Step("other", 1))), EMPLOYEE, ""));
    assertTrue(calls.isEmpty());
    assertThrows(IOException.class, () -> runner.execute(new SopDefinition("demo", 2, "输入",
        List.of(first, new SopDefinition.Step("next", 1))), EMPLOYEE, ""));
    assertEquals(List.of("first"), calls);
    assertThrows(IllegalArgumentException.class, () -> new SequentialWorkflows(List.of(next, next)));
    assertThrows(IllegalArgumentException.class, () -> new SopDefinition("demo", 1, "输入", null));
  }
}
