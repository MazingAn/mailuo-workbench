package mailuo.workbench.ai.conversation.application;

import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import mailuo.workbench.ai.conversation.api.ResourceContext.Ref;
import mailuo.workbench.ai.conversation.domain.AgentConversation;
import mailuo.workbench.ai.conversation.domain.AgentConversation.Turn;
import mailuo.workbench.platform.identity.api.Actor;

/** Coordinates prepare and publish without sending the candidate to the client. */
public final class GeneralTurns {
  public record ClientStep(int index, String prompt, TurnPlanner.Mode mode, String capability, List<Ref> references,
                           List<Ref> evidence, String matchLiteral) {}
  public record Plan(TurnPlanner.Mode mode, UUID turnId, TurnPlanner.Strategy strategy, String capability,
                     List<Ref> references, List<Ref> evidence, String matchLiteral, List<ClientStep> steps, List<String> employeeLookups,
                     DesktopIntents.Inference inference) {
    public Plan(TurnPlanner.Mode mode, UUID turnId, TurnPlanner.Strategy strategy, String capability,
                List<Ref> references, List<Ref> evidence, String matchLiteral, List<ClientStep> steps, List<String> employeeLookups) {
      this(mode, turnId, strategy, capability, references, evidence, matchLiteral, steps, employeeLookups, null);
    }
  }
  public record Choice(String value, String label) {}
  public record PendingInput(String turnId, String capability, List<Choice> choices, String requestedSubject, String question) {
    static PendingInput employee(String turnId, List<Choice> choices, String subject) {
      return new PendingInput(turnId, TurnIntent.Capability.PERSON.id(), choices, subject, "请选择要核对的员工编号。");
    }
  }
  private record Pending(String owner, String conversationId, String prompt, TurnPlanner.Route route,
                         Instant expiresAt, int protocol, List<String> employeeLookups, String precedingTurnId) {}
  private record Input(String chat, String prompt, List<Ref> references, int protocol, List<ContractCustomer.Mention> mentions, String head) {}

  private final AgentConversations conversations;
  private final TurnPlanner planner;
  private final FinalizeTurn finalizeTurn;
  private final Clock clock;
  private final DesktopIntents<Input,Plan> desktop;
  private final Map<UUID, Pending> pending = new HashMap<>();

  public GeneralTurns(AgentConversations conversations, TurnPlanner planner, FinalizeTurn finalizeTurn, Clock clock) {
    this.conversations = conversations;
    this.planner = planner;
    this.finalizeTurn = finalizeTurn;
    this.clock = clock;
    this.desktop = new DesktopIntents<>(clock, (id, inference) -> new Plan(TurnPlanner.Mode.INFER, id, TurnPlanner.Strategy.MODEL,
        "conversation.intent", List.of(), List.of(), null, List.of(), List.of(), inference));
  }

  public Plan prepare(Actor actor, String conversationId, String input, List<Ref> references, boolean modern) {
    return prepare(actor, conversationId, input, references, modern ? 2 : 1);
  }

  public Plan prepare(Actor actor, String conversationId, String input, List<Ref> references, int protocol) {
    return prepare(actor, conversationId, input, references, protocol, List.of());
  }

  public Plan prepare(Actor actor, String conversationId, String input, List<Ref> references, int protocol,
                      List<ContractCustomer.Mention> customerMentions) {
    return prepare(actor, conversationId, input, references, protocol, customerMentions, null);
  }

  public java.util.Optional<PendingInput> pendingInput(Actor actor, String conversationId) {
    var item = conversations.get(actor.employeeId(), conversationId);
    if (item.turns().stream().anyMatch(turn -> turn.sopId() != null)) return java.util.Optional.empty();
    var last = EmployeeSelection.recover(item.turns());
    var options = finalizeTurn.employeeOptions(actor, last);
    return options.isEmpty() ? java.util.Optional.empty() : java.util.Optional.of(PendingInput.employee(last.id(),
        options.stream().map(o -> new Choice(o.id(), o.name())).toList(),
        DirectoryQuestion.fromSourceKey(last.references().getFirst().id()).subject()));
  }

  public Plan prepare(Actor actor, String conversationId, String input, List<Ref> references, int protocol,
                      List<ContractCustomer.Mention> customerMentions, String expectedPreviousTurnId) {
    return prepare(actor, conversationId, input, references, protocol, customerMentions, expectedPreviousTurnId, null);
  }

  public Plan prepare(Actor actor, String conversationId, String input, List<Ref> references, int protocol,
                      List<ContractCustomer.Mention> customerMentions, String expectedPreviousTurnId, String selectedValue) {
    return prepare(actor, conversationId, input, references, protocol, customerMentions, expectedPreviousTurnId, selectedValue, null);
  }
  public enum PendingAction { CLARIFY, CANCEL }

  public Plan prepare(Actor actor, String conversationId, String input, List<Ref> references, int protocol,
                      List<ContractCustomer.Mention> customerMentions, String expectedPreviousTurnId, String selectedValue, PendingAction pendingAction) {
    if (input == null || input.isBlank() || input.length() > 16000)
      throw new IllegalArgumentException("请输入 1 至 16000 个字符");
    if (references != null && (references.size() > 8 || references.stream().anyMatch(GeneralTurns::invalid)))
      throw new IllegalArgumentException("对话引用无效");
    String prompt = input.strip();
    if (pendingAction != null && (protocol < 6 || selectedValue != null || expectedPreviousTurnId == null))
      throw new IllegalArgumentException("待确认操作须限定到当前轮次并单独提交");
    var item = conversations.get(actor.employeeId(), conversationId);
    if (item.turns().stream().anyMatch(turn -> turn.sopId() != null))
      throw new IllegalStateException("请从对应业务入口打开此对话");
    var previous = EmployeeSelection.recover(item.turns());
    if (expectedPreviousTurnId != null) {
      if (!EmployeeSelection.active(previous) || !previous.id().equals(expectedPreviousTurnId)
          || references != null && !references.isEmpty() || customerMentions != null && !customerMentions.isEmpty())
        throw new IllegalStateException("待确认项已变化，请刷新后重新选择。");
      var options = finalizeTurn.employeeOptions(actor, previous);
      var value = selectedValue == null ? prompt : selectedValue;
      boolean cancel = pendingAction == PendingAction.CANCEL || pendingAction == null && selectedValue == null && "取消".equals(value);
      if (options.isEmpty() || pendingAction == null && !cancel && options.stream().noneMatch(o -> o.id().equals(value)))
        throw new IllegalStateException("该员工选项已不可用，请刷新后重新选择。");
      var selection = new EmployeeSelection(previous.id(), previous.references(), cancel || pendingAction == PendingAction.CLARIFY ? null : value, cancel);
      var route = new TurnPlanner.Route(TurnPlanner.Mode.PUBLISH, TurnPlanner.Strategy.LOCAL, TurnIntent.Capability.PERSON,
          new PrepareTurn.Candidate(selection), List.of(), List.of());
      return finishPlan(actor, conversationId, prompt, protocol, route, previous.id(),null);
    }
    if (selectedValue != null) throw new IllegalArgumentException("选择员工时须提供对应对话轮次");
    if (customerMentions != null && (customerMentions.size() > 24 || customerMentions.stream().anyMatch(m -> m == null || !m.valid(prompt))))
      throw new IllegalArgumentException("客户匹配片段无效");
    var query = new Input(conversationId, prompt, references == null ? List.of() : List.copyOf(references), protocol,
        customerMentions == null ? List.of() : List.copyOf(customerMentions), head(item));
    if (protocol >= 6) return desktop.start(actor.employeeId(), conversationId, query, exchange -> plan(actor, item, query, exchange));
    return plan(actor, item, query, null);
  }

  private static String head(AgentConversation item) { return item.turns().isEmpty() ? null : item.turns().getLast().id(); }

  private Plan plan(Actor actor, AgentConversation item, Input query, TurnIntent.Exchange exchange) {
    var previous = EmployeeSelection.recover(item.turns());
    var receipt = query.protocol() >= 4 ? ContractProjectRequest.progressAnchor(query.chat(), previous, query.references()) : null;
    var currentPlanner = exchange == null ? planner : planner.withDesktopInference(exchange);
    currentPlanner = currentPlanner.withVerifiedHistory(ContextTargets.history(item.turns()));
    var route = currentPlanner.plan(actor, query.prompt(), query.references(), previous, query.protocol() >= 2, query.mentions(), receipt);
    return finishPlan(actor, query.chat(), query.prompt(), query.protocol(), route, query.head(),exchange == null ? null : exchange.negotiationId());
  }

  public DesktopIntents.Completion completeInference(Actor actor, String chat, UUID id, int attempt, TurnIntent.InferenceRequest request,
                                                     java.util.function.Supplier<DesktopIntents.Completion> gateway) {
    var session = desktop.get(actor.employeeId(), chat, id);
    checkHead(actor, session.input);
    return session.complete(attempt, request, gateway);
  }

  public Plan resumeInference(Actor actor, String chat, UUID id, DesktopIntents.Submission response) {
    var session = desktop.get(actor.employeeId(), chat, id);
    var item = checkHead(actor, session.input);
    var result = session.resume(response, exchange -> plan(actor, item, session.input, exchange));
    checkHead(actor, session.input);
    return result;
  }

  private AgentConversation checkHead(Actor actor, Input input) {
    var item = conversations.get(actor.employeeId(), input.chat());
    if (!java.util.Objects.equals(input.head(), head(item))) throw new TurnIntent.InferenceChanged();
    if (!input.references().isEmpty() && !finalizeTurn.authorized(actor, input.references())) throw new TurnIntent.InferenceChanged();
    return item;
  }

  private Plan finishPlan(Actor actor, String conversationId, String prompt, int protocol, TurnPlanner.Route route, String head,UUID negotiationId) {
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
        WorkPublication.log(prompt,negotiationId,0,route,"DELEGATED",route.evidence());
        return new Plan(route.mode(),null,route.strategy(),capability,route.references(),route.evidence(),null,List.of(),List.of());
      }
    var id = negotiationId == null ? UUID.randomUUID() : negotiationId;
    var employees = protocol >= 5 ? missingEmployees(actor, prompt, route) : List.<String>of();
    synchronized (pending) {
      var now = clock.instant();
      pending.values().removeIf(plan -> !plan.expiresAt().isAfter(now));
      if (pending.size() >= 512) throw new IllegalStateException("当前查询较多，请稍后重试");
      String preceding = protocol >= 6 ? java.util.Objects.toString(head, "") : null;
      pending.put(id, new Pending(actor.employeeId(), conversationId, prompt, route, now.plusSeconds(protocol >= 5 && !route.work().isEmpty() ? 1200 : 120),protocol,employees,preceding));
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
    var ready = new Pending(waiting.owner(), conversationId, waiting.prompt(), resolved,waiting.expiresAt(),waiting.protocol(),waiting.employeeLookups(),waiting.precedingTurnId());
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
          .publish(actor,conversationId,turnId,plan.prompt(),route,inputs,plan.protocol(),plan.precedingTurnId());
    if (!inputs.isEmpty()) throw new IllegalArgumentException("单项查询不接收分项结果");
    var result=verifier.publish(actor,conversationId,turnId.toString(),plan.prompt(),route.candidate(),plan.precedingTurnId());
    var status = result.awaitingCapability() == null ? WorkPublication.status(route,result.references(),result.actionDraft()) : "NEEDS_INPUT";
    var selection = route.candidate().employeeSelection();
    if (selection != null && result.awaitingCapability() == null)
      status = selection.cancelled() || !result.references().isEmpty() ? "DONE" : "UNAVAILABLE";
    WorkPublication.log(plan.prompt(),turnId,0,route,status,result.references());
    return result;
  }

  private static boolean invalid(Ref ref) {
    return !ResourceContexts.validId(ref);
  }
}
