package mailuo.workbench.ai.conversation.application;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Clock;
import java.util.List;
import mailuo.workbench.ai.conversation.api.ResourceContext.Label;
import mailuo.workbench.ai.conversation.api.ResourceContext.Ref;
import mailuo.workbench.ai.conversation.api.ResourceContext.Summary;
import mailuo.workbench.ai.conversation.port.out.ResourceProvider;
import mailuo.workbench.platform.identity.api.AccessDenied;
import mailuo.workbench.platform.identity.api.Actor;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ScopedTurnTests {
  @ParameterizedTest
  @ValueSource(strings = {"CONTRACT_INTAKE", "CONTRACT_FOLLOW_UP"})
  void countThenAskForNamesUsesRevalidatedSourcesWithoutCreatingAGeneralConversation(String scene) {
    var directory = new Directory();
    var resources = new ResourceContexts(List.of(directory), Clock.systemUTC());
    var verified = new FinalizeTurn(null, null, directory::answer, null);
    var planner = new TurnPlanner(new PrepareTurn(null), (actor,prompt,context) -> {
      assertTrue(context.previousCapability().isEmpty());
      return new TurnIntent.Decision("conversation.clarify", "");
    }, null, resources, verified);
    var employee = new Actor("reader");
    var count = planner.planScoped(employee, "公司有多少人？", List.of(), scene, List.of());
    assertEquals("ANSWER", count.mode());
    assertEquals("employee.count", count.capability());
    assertEquals("目前有两位在职员工。", count.reply());
    var names = planner.planScoped(employee, "分别是谁？", List.of(), scene, count.references());
    assertEquals("ANSWER", names.mode());
    assertEquals("employee.roster", names.capability());
    assertEquals("甲、乙", names.reply());
    assertEquals(List.of(new Ref(DirectoryQuestion.SOURCE,"roster#current")), names.references());
    directory.allowed = false;
    var revoked = planner.planScoped(employee, "分别是谁？", List.of(), scene, count.references());
    assertEquals("conversation.clarify", revoked.capability());
    assertTrue(revoked.references().isEmpty());
  }

  private static class Directory implements ResourceProvider {
    boolean allowed = true;
    @Override public String kind() { return DirectoryQuestion.SOURCE; }
    @Override public List<Label> search(Actor actor, String query, int limit) { return List.of(); }
    @Override public Summary resolve(Actor actor, String id) {
      if (!allowed || !actor.employeeId().equals("reader")) throw new AccessDenied();
      var label = new Label(new Ref(kind(),id), "通讯录", "", List.of(), 1);
      return new Summary(label, id.equals("count#current") ? "目前有两位在职员工。" : "甲、乙");
    }
    Summary answer(Actor actor, DirectoryQuestion question) {
      return resolve(actor, question.kind() == DirectoryQuestion.Kind.COUNT ? "count#current" : "roster#current");
    }
  }
}
