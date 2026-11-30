package mailuo.workbench.ai.conversation.application;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.Clock;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import mailuo.workbench.ai.conversation.api.ResourceContext.Ref;
import mailuo.workbench.ai.conversation.domain.AgentConversation.Turn;
import mailuo.workbench.platform.identity.api.Actor;
import tools.jackson.databind.json.JsonMapper;

/** A local contract transcript can resume only the candidate set this workstation verified for that scope. */
public final class ScopedTurns {
  public record Scope(Actor actor, String scene, String objectId, boolean fullAccess) {
    String scopeKey() { return scene + "/" + fullAccess + "/" + objectId; }
  }
  public record EmployeeContinuation(List<Ref> references, String signature, String turnId) {}
  public record ContextReceipt(List<Ref> references, String signature, String turnId, String awaitingOperation) {
    public ContextReceipt(List<Ref> references, String signature, String turnId) { this(references,signature,turnId,null); }
  }
  public enum Action { SELECT, CLARIFY, CANCEL, NEW }
  public record Selection(String turnId, String value, Action action) {}
  public record Result(String mode, String capability, String reply, List<Ref> references,
                       List<TurnPlanner.ScopedPart> parts, EmployeeContinuation employeeContinuation,
                       UUID turnId, DesktopIntents.Inference inference, ContextReceipt contextReceipt) {
    Result(String mode, String capability, String reply, List<Ref> references, List<TurnPlanner.ScopedPart> parts,
           EmployeeContinuation employeeContinuation) { this(mode,capability,reply,references,parts,employeeContinuation,null,null,null); }
  }
  private record Input(String prompt, List<Ref> explicit, EmployeeContinuation pending, Selection selection, ContextReceipt receipt) {}
  private final DesktopIntents<Input,Result> desktop = new DesktopIntents<>(Clock.systemUTC(),
      (id, inference) -> new Result("INFER",null,null,List.of(),List.of(),null,id,inference,null));

  private final TurnPlanner planner;
  private final JsonMapper json = JsonMapper.builder().build();
  private final SecretKey key;

  public ScopedTurns(TurnPlanner planner, SecretKey receiptKey) {
    this.planner = planner;
    this.key = java.util.Objects.requireNonNull(receiptKey);
  }

  public Result plan(Scope scope, String prompt, List<Ref> explicit, List<Ref> previous, EmployeeContinuation pending) {
    return plan(scope, prompt, explicit, previous, pending, null);
  }

  public Result plan(Scope scope, String prompt, List<Ref> explicit, List<Ref> previous,
                     EmployeeContinuation pending, Selection selection) {
    return plan(planner, scope, prompt, explicit, previous, pending, selection);
  }

  public Result prepareDesktop(Scope scope, String prompt, List<Ref> explicit, List<Ref> previous, EmployeeContinuation pending, Selection selection) {
    return prepareDesktop(scope,prompt,explicit,previous,pending,selection,null);
  }

  public Result prepareDesktop(Scope scope, String prompt, List<Ref> explicit, List<Ref> previous, EmployeeContinuation pending, Selection selection, ContextReceipt receipt) {
    var input = new Input(prompt, explicit, pending, selection,receipt);
    return desktop.start(scope.actor().employeeId(),scope.scopeKey(),input,exchange -> desktopPlan(scope,input,exchange));
  }

  private Result desktopPlan(Scope scope, Input input, TurnIntent.Exchange exchange) {
    var verified = verifiedHistory(scope,input.receipt());
    var current = planner.withDesktopInference(exchange).withVerifiedHistory(verified);
    if (input.pending() == null && input.selection() == null && validSlotReceipt(scope,input.receipt())) {
      var receipt = input.receipt();
      var open = new Turn(receipt.turnId(),null,"","",null,Instant.EPOCH,List.of(),null,receipt.awaitingOperation());
      return result(scope,current.planScoped(scope.actor(),input.prompt(),input.explicit(),scope.scene(),List.of(),open));
    }
    return plan(current,scope,input.prompt(),input.explicit(),verified,input.pending(),input.selection());
  }

  public DesktopIntents.Completion complete(Scope scope, UUID id, int attempt, TurnIntent.InferenceRequest request,
                                            Supplier<DesktopIntents.Completion> gateway) {
    return desktop.get(scope.actor().employeeId(),scope.scopeKey(),id).complete(attempt,request,gateway);
  }

  public Result resume(Scope scope, UUID id, DesktopIntents.Submission response) {
    var session = desktop.get(scope.actor().employeeId(),scope.scopeKey(),id);
    return session.resume(response,exchange -> desktopPlan(scope,session.input,exchange));
  }

  private Result plan(TurnPlanner planner, Scope scope, String prompt, List<Ref> explicit, List<Ref> previous,
                     EmployeeContinuation pending, Selection selection) {
    var last = verifiedTurn(scope, pending);
    if (selection != null) {
      if (last == null || !last.id().equals(selection.turnId()) || explicit == null || !explicit.isEmpty())
        throw new IllegalStateException("待确认项已变化，请刷新后重新选择。");
      if (selection.action() == null || selection.action() != Action.SELECT && selection.value() != null)
        throw new IllegalArgumentException("待确认项操作无效");
      if (selection.action() == Action.NEW)
        return result(scope, planner.planScoped(scope.actor(), prompt, explicit, scope.scene(), List.of(), null));
      return result(scope, planner.scopedSelection(scope.actor(), last, selection));
    }
    if (pending != null && last == null)
      return new Result("ANSWER", TurnIntent.Capability.PERSON.id(), "上轮员工候选已失效，请重新提供要查询的姓名或员工编号。", List.of(), List.of(), null);
    return result(scope, planner.planScoped(scope.actor(), prompt, explicit, scope.scene(), previous, last));
  }

  public GeneralTurns.PendingInput pendingInput(Scope scope, EmployeeContinuation pending) {
    var turn = verifiedTurn(scope, pending);
    if (turn == null) return null;
    var choices = planner.scopedEmployeeOptions(scope.actor(), turn).stream()
        .map(option -> new GeneralTurns.Choice(option.id(), option.name())).toList();
    return choices.isEmpty() ? null : GeneralTurns.PendingInput.employee(turn.id(), choices,
        DirectoryQuestion.fromSourceKey(turn.references().getFirst().id()).subject());
  }

  private Turn verifiedTurn(Scope scope, EmployeeContinuation pending) {
    if (pending == null || pending.turnId() == null || pending.turnId().length() != 36) return null;
    var refs = pending.references();
    if (refs == null || refs.isEmpty() || refs.size() > 50 || refs.stream().anyMatch(ref -> !ResourceContexts.validId(ref))
        || pending.signature() == null || pending.signature().length() != 64 || !MessageDigest.isEqual(
            signature(scope, refs, pending.turnId()).getBytes(StandardCharsets.US_ASCII), pending.signature().getBytes(StandardCharsets.US_ASCII))) return null;
    return new Turn(pending.turnId(), null, "", "", null, Instant.EPOCH, refs, null, TurnIntent.Capability.PERSON.id());
  }

  public Result employee(Scope scope, String literal, List<DirectoryQuestion.EmployeeHint> hints) {
    return result(scope, planner.scopedEmployee(scope.actor(), literal, hints));
  }

  private Result result(Scope scope, TurnPlanner.Scoped plan) {
    EmployeeContinuation pending = null;
    if (plan.awaitingEmployee() && !plan.references().isEmpty()) {
      var id = UUID.randomUUID().toString();
      pending = new EmployeeContinuation(plan.references(), signature(scope, plan.references(), id), id);
    }
    ContextReceipt context = null;
    if (plan.awaitingOperation() != null) {
      var id = UUID.randomUUID().toString();
      var operation = plan.awaitingOperation();
      context = new ContextReceipt(List.of(),signature(scope,List.of(),"missing-input/v1/"+operation+"/"+id),id,operation);
    } else if (pending == null && !plan.references().isEmpty() && plan.references().size() <= 50 && plan.parts().size() <= 1) {
      var id = UUID.randomUUID().toString();
      context = new ContextReceipt(plan.references(), signature(scope,plan.references(),"context/v1/" + id),id);
    }
    return new Result(plan.mode(), plan.capability(), plan.reply(), plan.references(), plan.parts(), pending,null,null,context);
  }

  List<Ref> verifiedHistory(Scope scope, ContextReceipt receipt) {
    if (receipt == null || receipt.awaitingOperation() != null) return List.of();
    if (receipt.turnId() == null || receipt.turnId().length() != 36 || receipt.signature() == null || receipt.signature().length() != 64
        || receipt.references() == null || receipt.references().isEmpty() || receipt.references().size() > 50
        || receipt.references().stream().anyMatch(ref -> !ResourceContexts.validId(ref))) return List.of();
    var expected = signature(scope,receipt.references(),"context/v1/" + receipt.turnId());
    return MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII),receipt.signature().getBytes(StandardCharsets.US_ASCII))
        ? List.copyOf(receipt.references()) : List.of();
  }

  boolean validSlotReceipt(Scope scope, ContextReceipt receipt) {
    if (receipt == null || receipt.references() == null || !receipt.references().isEmpty()
        || receipt.awaitingOperation() == null || receipt.awaitingOperation().length() > 80
        || receipt.turnId() == null || receipt.turnId().length() != 36 || receipt.signature() == null || receipt.signature().length() != 64)
      return false;
    var expected = signature(scope,List.of(),"missing-input/v1/"+receipt.awaitingOperation()+"/"+receipt.turnId());
    return MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII), receipt.signature().getBytes(StandardCharsets.US_ASCII));
  }

  private String signature(Scope scope, List<Ref> refs, String turnId) {
    try {
      var mac = Mac.getInstance("HmacSHA256");
      mac.init(key);
      return HexFormat.of().formatHex(mac.doFinal(json.writeValueAsBytes(
          List.of(scope.actor().employeeId(), scope.scene(), scope.objectId(), scope.fullAccess(), turnId, refs))));
    } catch (GeneralSecurityException unavailable) {
      throw new IllegalStateException("无法核验合同对话的员工候选", unavailable);
    }
  }
}
