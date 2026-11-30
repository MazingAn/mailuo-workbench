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
import org.junit.jupiter.api.Test;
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
    var key = new javax.crypto.spec.SecretKeySpec(new byte[32], "HmacSHA256");
    var scoped = new ScopedTurns(planner,key);
    var scope = new ScopedTurns.Scope(employee,scene,"contract-a",true);
    var receipt = scoped.plan(scope,"公司有多少人？",List.of(),List.of(),null).contextReceipt();
    assertNotNull(receipt);
    assertEquals(count.references(), new ScopedTurns(planner,key).verifiedHistory(scope,receipt));
    assertTrue(scoped.verifiedHistory(new ScopedTurns.Scope(employee, scene,"contract-b",true),receipt).isEmpty());
    assertTrue(scoped.verifiedHistory(new ScopedTurns.Scope(new Actor("other"),scene,"contract-a",true),receipt).isEmpty());
    assertTrue(scoped.verifiedHistory(scope,new ScopedTurns.ContextReceipt(List.of(new Ref("PROJECT","other")),receipt.signature(),receipt.turnId())).isEmpty());
    assertNull(scoped.pendingInput(scope,new ScopedTurns.EmployeeContinuation(receipt.references(),receipt.signature(),receipt.turnId())));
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

  @ParameterizedTest @ValueSource(strings = {"CONTRACT_INTAKE", "CONTRACT_FOLLOW_UP"})
  void desktopInferenceForContractDialogueRequiresItsOwnGrantAndReusesTheGatewayResult(String scene) {
    var reader = new Actor("reader");
    var directory = new Directory();
    var resources = new ResourceContexts(List.of(directory), Clock.systemUTC());
    String question = "你知道王晨是谁吗";
    var request = new TurnIntent.InferenceRequest("company-model","registered capabilities",question,128);
    var interpreter = new TurnIntent.Interpreter() {
      public TurnIntent.Decision interpret(Actor a,String prompt,TurnIntent.Context context) {
        throw new AssertionError("desktop flow cannot call the standalone classifier");
      }
      public TurnIntent.Decision interpret(Actor a,String prompt,TurnIntent.Context context,TurnIntent.Exchange exchange) {
        assertEquals("gateway-json",exchange.complete(request));
        return new TurnIntent.Decision("conversation.general","");
      }
    };
    var turns = new ScopedTurns(new TurnPlanner(new PrepareTurn(null),interpreter,null,resources,
        new FinalizeTurn(null,null,directory::answer,resources)), new javax.crypto.spec.SecretKeySpec(new byte[32], "HmacSHA256"));
    var scope = new ScopedTurns.Scope(reader,scene,"contract-a",true);
    var challenge = turns.prepareDesktop(scope,question,List.of(),List.of(),null,null);
    assertEquals("INFER",challenge.mode());
    assertEquals(1,challenge.inference().attempt());
    var gateway = new DesktopIntents.Completion("gateway-json","proposal","stop");
    for (var other:List.of(new ScopedTurns.Scope(reader,scene,"contract-b",true),
        new ScopedTurns.Scope(new Actor("second"),scene,"contract-a",true), new ScopedTurns.Scope(reader,scene,"contract-a",false))) {
      assertThrows(TurnIntent.InferenceChanged.class,() -> turns.complete(other,challenge.turnId(),1,request,() -> gateway));
    }
    assertEquals(gateway,turns.complete(scope,challenge.turnId(),1,request,() -> gateway));
    assertEquals(gateway,turns.complete(scope,challenge.turnId(),1,request,() -> { throw new AssertionError("duplicate charge"); }));
    var proposal = new DesktopIntents.Submission(1,"proposal","stop",null);
    assertEquals("DELEGATE", turns.resume(scope,challenge.turnId(),proposal).mode());
  }

  @Test void anInterpreterReturningACannedPlanCannotExecuteWithoutTheGatewayCompletion() {
    var directory = new Directory();
    var resources = new ResourceContexts(List.of(directory),Clock.systemUTC());
    var shortcut = new TurnIntent.Interpreter() {
      public TurnIntent.Decision interpret(Actor a,String prompt,TurnIntent.Context context) { throw new AssertionError(); }
      public TurnIntent.Decision interpret(Actor a,String prompt,TurnIntent.Context context,TurnIntent.Exchange exchange) {
        return new TurnIntent.Decision("employee.count","");
      }
    };
    var planner = new TurnPlanner(new PrepareTurn(null),shortcut,null,resources,
        new FinalizeTurn(null,null,(a,q)->fail("未向模型提交，不能执行查询"),resources));
    var turns = new ScopedTurns(planner,new javax.crypto.spec.SecretKeySpec(new byte[32],"HmacSHA256"));
    var scope = new ScopedTurns.Scope(new Actor("reader"),"CONTRACT_FOLLOW_UP","contract-a",true);
    var failure = assertThrows(TurnIntent.Unavailable.class,
        () -> turns.prepareDesktop(scope,"公司有多少人",List.of(),List.of(),null,null));
    assertEquals(TurnIntent.Failure.INVALID_PLAN,failure.reason());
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
