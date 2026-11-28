package mailuo.workbench.ai.conversation.application;

import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import mailuo.workbench.ai.conversation.api.ResourceContext.Ref;
import mailuo.workbench.ai.conversation.domain.AgentConversation.Turn;
import mailuo.workbench.platform.identity.api.Actor;

/** Coordinates prepare and publish without sending the candidate to the client. */
public final class GeneralTurns {
  public record ClientStep(int index, String prompt, TurnPlanner.Mode mode, String capability, List<Ref> references,
                           List<Ref> evidence, String matchLiteral) {}
  public record Plan(TurnPlanner.Mode mode, UUID turnId, TurnPlanner.Strategy strategy, String capability,
                     List<Ref> references, List<Ref> evidence, String matchLiteral, List<ClientStep> steps, List<String> employeeLookups) {}
  private record Pending(String owner, String conversationId, String prompt, TurnPlanner.Route route,
                         Instant expiresAt, int protocol, List<String> employeeLookups) {}

  private final AgentConversations conversations;
  private final TurnPlanner planner;
  private final FinalizeTurn finalizeTurn;
  private final Clock clock;
  private final Map<UUID, Pending> pending = new HashMap<>();

  public GeneralTurns(AgentConversations conversations, TurnPlanner planner, FinalizeTurn finalizeTurn, Clock clock) {
    this.conversations = conversations;
    this.planner = planner;
    this.finalizeTurn = finalizeTurn;
    this.clock = clock;
  }

  public Plan prepare(Actor actor, String conversationId, String input, List<Ref> references, boolean modern) {
    return prepare(actor, conversationId, input, references, modern ? 2 : 1);
  }

  public Plan prepare(Actor actor, String conversationId, String input, List<Ref> references, int protocol) {
    return prepare(actor, conversationId, input, references, protocol, List.of());
  }

  public Plan prepare(Actor actor, String conversationId, String input, List<Ref> references, int protocol,
                      List<ContractCustomer.Mention> customerMentions) {
    if (input == null || input.isBlank() || input.length() > 16000)
      throw new IllegalArgumentException("请输入 1 至 16000 个字符");
    if (references != null && (references.size() > 8 || references.stream().anyMatch(GeneralTurns::invalid)))
      throw new IllegalArgumentException("对话引用无效");
    String prompt = input.strip();
    var item = conversations.get(actor.employeeId(), conversationId);
    if (item.turns().stream().anyMatch(turn -> turn.sopId() != null))
      throw new IllegalStateException("请从对应业务入口打开此对话");
    var previous = item.turns().isEmpty() ? null : item.turns().getLast();
    var receipt = protocol >= 4 ? ContractProjectRequest.progressAnchor(conversationId, previous, references) : null;
    var route = planner.plan(actor, prompt, references == null ? List.of() : references, previous, protocol >= 2,
        customerMentions == null ? List.of() : customerMentions, receipt);
    if (protocol < 4 && route.capability() == TurnIntent.Capability.LINK_PROJECT
        && route.candidate() != null && route.candidate().draft() != null) {
      route = TurnPlanner.message(TurnIntent.Capability.LINK_PROJECT,
          "此版本工作台还不能打开关联确认卡。请重新打开更新后的工作台，在本对话重新发起关联。", false);
    }
    if (route.mode() == TurnPlanner.Mode.GROUND && protocol < 3)
      route = planner.matchCustomer(actor, route.lookup(), List.of(), false, false);
    var capability = route.operation();
    if (route.mode() != TurnPlanner.Mode.PUBLISH && route.mode() != TurnPlanner.Mode.GROUND)
      {
        WorkPublication.log(prompt,null,0,route,"DELEGATED",route.evidence());
        return new Plan(route.mode(),null,route.strategy(),capability,route.references(),route.evidence(),null,List.of(),List.of());
      }
    var id = UUID.randomUUID();
    var employees = protocol >= 5 ? missingEmployees(actor, prompt, route) : List.<String>of();
    synchronized (pending) {
      var now = clock.instant();
      pending.values().removeIf(plan -> !plan.expiresAt().isAfter(now));
      if (pending.size() >= 512) throw new IllegalStateException("当前查询较多，请稍后重试");
      pending.put(id, new Pending(actor.employeeId(), conversationId, prompt, route, now.plusSeconds(protocol >= 5 && !route.work().isEmpty() ? 1200 : 120),protocol,employees));
    }
    return receipt(id,route,protocol,employees);
  }

  private List<String> missingEmployees(Actor actor, String prompt, TurnPlanner.Route route) {
    var work = route.work().isEmpty() ? List.of(new TurnPlanner.Work(prompt, route)) : route.work();
    return work.stream().map(item -> finalizeTurn.missingEmployee(actor, item.route(), item.clause()))
        .filter(java.util.Objects::nonNull).distinct().toList();
  }

  private static Plan receipt(UUID id, TurnPlanner.Route route, int protocol, List<String> employees) {
    var steps = new java.util.ArrayList<ClientStep>();
    if (protocol >= 5) for (int i=0; i<route.work().size(); i++) {
      var item = route.work().get(i);
      var child = item.route();
      if (child.mode() != TurnPlanner.Mode.PUBLISH)
        steps.add(new ClientStep(i,item.clause(),child.mode(),child.operation(),child.references(),child.evidence(),
            child.lookup()==null ? null : child.lookup().literal()));
    }
    return new Plan(route.mode(), id, route.strategy(), route.operation(), List.of(), List.of(),
        route.lookup() == null ? null : route.lookup().literal(),List.copyOf(steps),employees);
  }

  public Plan matchCustomer(Actor actor, String conversationId, UUID turnId, List<ContractCustomer.Suggestion> suggestions,
                            boolean available, boolean overflow) {
    var waiting = pending(actor, conversationId, turnId);
    if (waiting.route().mode() != TurnPlanner.Mode.GROUND)
      return receipt(turnId,waiting.route(),waiting.protocol(),waiting.employeeLookups());
    var resolved = planner.matchCustomer(actor, waiting.route().lookup(), suggestions, available, overflow);
    var ready = new Pending(waiting.owner(), conversationId, waiting.prompt(), resolved,waiting.expiresAt(),waiting.protocol(),waiting.employeeLookups());
    synchronized (pending) {
      var current = pending(actor, conversationId, turnId);
      if (current != waiting) return receipt(turnId,current.route(),current.protocol(),current.employeeLookups());
      pending.put(turnId, ready);
    }
    return receipt(turnId,resolved,waiting.protocol(),ready.employeeLookups());
  }

  private Pending pending(Actor actor, String conversationId, UUID turnId) {
    Pending plan;
    synchronized (pending) { plan = pending.get(turnId); }
    if (plan == null || !plan.expiresAt().isAfter(clock.instant()) || !plan.owner().equals(actor.employeeId())
        || !plan.conversationId().equals(conversationId))
      throw new IllegalStateException("本轮查询已不可用，请重新发送");
    return plan;
  }

  public Turn publish(Actor actor, String conversationId, UUID turnId) {
    return publish(actor,conversationId,turnId,List.of());
  }

  public Turn publish(Actor actor,String conversationId,UUID turnId,List<WorkPublication.Input> inputs) {
    return publish(actor,conversationId,turnId,inputs,List.of());
  }

  public Turn publish(Actor actor,String conversationId,UUID turnId,List<WorkPublication.Input> inputs,
                      List<DirectoryQuestion.EmployeeHint> hints) {
    var plan = pending(actor, conversationId, turnId);
    DirectoryQuestion.EmployeeHint.validate(plan.employeeLookups(), hints);
    var verifier = finalizeTurn.withEmployeeHints(hints);
    if (plan.route().mode() != TurnPlanner.Mode.PUBLISH) throw new IllegalStateException("客户候选尚未核验");
    var route = plan.route();
    if (!route.work().isEmpty())
      return new WorkPublication(verifier,planner,conversations,clock)
          .publish(actor,conversationId,turnId,plan.prompt(),route,inputs,plan.protocol());
    if (!inputs.isEmpty()) throw new IllegalArgumentException("单项查询不接收分项结果");
    var result=verifier.publish(actor,conversationId,turnId.toString(),plan.prompt(),route.candidate());
    var status = result.awaitingCapability() == null ? WorkPublication.status(route,result.references(),result.actionDraft()) : "NEEDS_INPUT";
    WorkPublication.log(plan.prompt(),turnId,0,route,status,result.references());
    return result;
  }

  private static boolean invalid(Ref ref) {
    return !ResourceContexts.validId(ref);
  }
}
