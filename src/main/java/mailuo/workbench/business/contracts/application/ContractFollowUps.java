package mailuo.workbench.business.contracts.application;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import mailuo.workbench.business.contracts.api.ContractFile.State;
import mailuo.workbench.business.contracts.api.ContractFollowUp.*;
import mailuo.workbench.business.contracts.api.ContractIntake;
import mailuo.workbench.business.contracts.api.ContractIntake.Clause;
import mailuo.workbench.business.contracts.api.ContractLifecycle;
import mailuo.workbench.business.contracts.port.out.ContractFollowUpStore;
import mailuo.workbench.business.contracts.port.out.ContractFollowUpStore.TaskLink;
import mailuo.workbench.platform.identity.api.Actor;

public final class ContractFollowUps {
  public record Assignee(String employee, String organization) {}
  public interface Tasks {
    Assignee assignee(State contract, Node node);
    boolean isOpen(String taskId);
    boolean isOwner(String taskId, String employee);
    void ensure(String taskId, String title, Assignee assignee);
    void resolve(String taskId);
  }

  private final ContractManagement access;
  private final ContractFollowUpStore store;
  private final Tasks tasks;
  private final Clock clock;
  private final ZoneId zone;
  private final int leadDays;
  private final int repeatDays;

  public ContractFollowUps(ContractManagement access, ContractFollowUpStore store, Tasks tasks, Clock clock,
      ZoneId zone, int leadDays, int repeatDays) {
    if (leadDays < 0 || repeatDays < 1) throw new IllegalArgumentException("合同提醒周期无效");
    this.access = access;
    this.store = store;
    this.tasks = tasks;
    this.clock = clock;
    this.zone = zone;
    this.leadDays = leadDays;
    this.repeatDays = repeatDays;
  }

  public Plan plan(Actor actor, String contractId) {
    var scope = access.followUp(actor, contractId);
    var contract = scope.contract();
    var links = store.tasks(contractId);
    var date = today();
    var nodes = currentNodes(contract, date).stream()
        .filter(node -> scope.allNodes() || node.kind() == Kind.PAYMENT)
        .map(node -> {
          var link = links.get(node.id());
          var assignment = actionable(node) || needsEvidence(node) ? tasks.assignee(contract, node) : null;
          return new Node(node.id(), node.kind(), node.label(), node.plannedOn(), node.actualOn(), node.source(),
              node.actualSource(), node.state(), link == null || !tasks.isOpen(link.taskId()) ? null : link.taskId(),
              (actionable(node) || needsEvidence(node)) && assignment == null ? "UNASSIGNED" : null,
              scope.allNodes() || link != null && tasks.isOwner(link.taskId(), actor.employeeId()), node.dueRule(),
              node.agreedOn(), node.expectedOn(), scope.allNodes() || node.deadlineChange() == null
                  ? node.deadlineChange() : node.deadlineChange().withoutAcceptanceEvidence());
        }).toList();
    var material = contract.draft();
    var details = material.intake();
    // 财务跟进使用 access.followUp 已选择的发布版，只投影财务字段，不能带出技术或双方资料。
    var summary = new Summary(material.amount(), material.currency(), material.amountSource(),
        scope.allNodes() && details != null ? details.summary() : null,
        scope.allNodes() ? material.technicalExcerpt() : null, scope.allNodes() ? material.technicalSource() : null,
        scope.allNodes() && details != null ? details.deliveryCycle() : null,
        material.signedOn(), contract.lifecycle().status().name(),
        scope.allNodes() && details != null ? details.partyA() : null,
        scope.allNodes() && details != null ? details.partyB() : null,
        scope.allNodes() && details != null ? details.ourSide() : null, material.revision());
    return new Plan(contractId, contract.record().number(), contract.record().title(), nodes, scope.allNodes(), date.toString(), summary);
  }

  public String customerForPlan(Actor actor, String contractId) {
    return access.followUp(actor, contractId).contract().record().customerId();
  }

  public Plan forTask(Actor actor, String taskId) {
    return plan(actor, store.contractForTask(taskId).orElseThrow(ContractManagement.Missing::new));
  }

  public void fulfillmentChanged(String contractId, ContractLifecycle.Status status) {
    try {
      if (status == ContractLifecycle.Status.COMPLETED || status == ContractLifecycle.Status.TERMINATED)
        store.tasks(contractId).keySet().forEach(node -> resolveLink(contractId, node));
      else if (status != ContractLifecycle.Status.UNRECORDED) resolveLink(contractId, "status");
    } catch (RuntimeException failure) {
      System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING, "履约状态已更新，待办关闭待核对");
    }
  }

  public Plan recordActual(Actor actor, String contractId, String nodeId, Actual actual) {
    var scope = access.followUp(actor, contractId);
    var date = today();
    var node = currentNodes(scope.contract(), date).stream()
        .filter(item -> item.id().equals(nodeId) && (scope.allNodes() || item.kind() == Kind.PAYMENT))
        .filter(item -> item.kind() == Kind.PAYMENT || item.kind() == Kind.DELIVERY)
        .findFirst().orElseThrow(ContractManagement.Missing::new);
    if (!scope.allNodes()) {
      var assignment = store.tasks(contractId).get(node.id());
      if (assignment == null || !tasks.isOwner(assignment.taskId(), actor.employeeId())) throw new ContractManagement.Missing();
    }
    if (actual == null || LocalDate.parse(actual.actualOn()).isAfter(date))
      throw new IllegalArgumentException("实际发生日期不能晚于今天");
    store.recordActual(contractId, node.id(), actual, actor.employeeId(), clock.instant());
    var links = store.tasks(contractId);
    for (var updated : currentNodes(scope.contract(), date)) {
      var link = links.get(updated.id());
      if (link != null && (updated.actualOn() != null || dateReviewResolved(updated, link))) resolve(link);
    }
    return plan(actor, contractId);
  }

  public Plan recordPlan(Actor actor, String contractId, String nodeId, Planned planned) {
    var scope = access.followUp(actor, contractId);
    if (!scope.allNodes() || currentNodes(scope.contract(), today()).stream().noneMatch(node -> node.id().equals(nodeId)
        && actionable(node) && (node.kind() == Kind.DELIVERY || node.kind() == Kind.PAYMENT)))
      throw new ContractManagement.Missing();
    store.recordPlan(contractId, nodeId, planned, actor.employeeId(), clock.instant());
    resolveLink(contractId, nodeId);
    return plan(actor, contractId);
  }

  private void resolveLink(String contractId, String nodeId) {
    var link = store.tasks(contractId).get(nodeId);
    if (link != null) resolve(link);
  }

  private void resolve(TaskLink link) {
    try { tasks.resolve(link.taskId()); }
    catch (RuntimeException failure) {
      System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING, "合同节点已保存，待办状态留待下一轮核对");
    }
  }

  private static boolean dateReviewResolved(Node node, TaskLink link) {
    return node.plannedOn() != null && link.period().startsWith("review-");
  }

  public void contractDeleted(String contractId) {
    try {
      for (var link : store.tasks(contractId).values()) tasks.resolve(link.taskId());
      store.finishRemoval(contractId);
    } catch (RuntimeException failure) {
      System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING, "合同已删除，待办关闭留待下一轮核对");
    }
  }

  /** Spring dispatches this batch. Task identifiers make repeat scans and service restarts idempotent. */
  public void dispatch() {
    String removed = "";
    for (;;) {
      var batch = store.pendingRemovalAfter(removed, 100);
      if (batch.isEmpty()) break;
      batch.forEach(this::contractDeleted);
      removed = batch.getLast();
    }
    var date = today();
    String cursor = "";
    for (;;) {
      var batch = store.activeAfter(cursor, 100);
      if (batch.isEmpty()) return;
      for (var contract : batch) {
        try { dispatch(contract, date); }
        catch (RuntimeException failure) {
          System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING, "合同跟进待办派发失败，下一轮重试");
        }
      }
      cursor = batch.getLast().record().id();
    }
  }

  private void dispatch(State contract, LocalDate today) {
    var id = contract.record().id();
    var links = store.tasks(id);
    for (var node : currentNodes(contract, today)) {
      var period = period(node, today);
      var previous = links.get(node.id());
      if (previous != null && (node.actualOn() != null || dateReviewResolved(node, previous))) resolve(previous);
      if (period == null) {
        continue;
      }
      if (previous != null) {
        if (previous.period().equals(period)) continue;
        if (needsEvidence(node)) resolveLink(id, node.id());
        if (tasks.isOpen(previous.taskId())) continue;
      }
      var assignee = tasks.assignee(contract, node);
      if (assignee == null) continue;
      if (store.isDeleted(id)) return;
      String taskId = "contract-follow-up-" + key(id, node.id(), period);
      String title = node.kind() == Kind.STATUS ? "核对合同履约状态"
          : needsEvidence(node) ? "补齐合同履约凭证"
          : node.state() == mailuo.workbench.business.contracts.api.ContractFollowUp.State.DATE_NEEDED ? "核对合同节点日期"
          : node.kind() == Kind.PAYMENT ? "核对合同款项" : "核对合同交付与验收";
      tasks.ensure(taskId, title, assignee);
      store.linkTask(id, node.id(), new TaskLink(taskId, period));
      if (store.isDeleted(id)) {
        contractDeleted(id);
        return;
      }
    }
  }

  private String period(Node node, LocalDate date) {
    if (needsEvidence(node)) return "closure-evidence-review";
    if (!actionable(node)) return null;
    if (node.plannedOn() == null) return "review-" + date.toEpochDay() / repeatDays;
    var due = LocalDate.parse(node.plannedOn());
    if (date.isBefore(due.minusDays(leadDays))) return null;
    if (date.isBefore(due)) return due + "-advance";
    return due + "-due-" + ChronoUnit.DAYS.between(due, date) / repeatDays;
  }

  private static boolean needsEvidence(Node node) {
    return node.state() == mailuo.workbench.business.contracts.api.ContractFollowUp.State.EVIDENCE_NEEDED;
  }

  private List<Node> currentNodes(State contract, LocalDate date) {
    return nodes(contract, store.actuals(contract.record().id()), store.planned(contract.record().id()), date);
  }

  static List<Node> nodes(State contract, Map<String, Actual> actuals, Map<String, Planned> plans, LocalDate today) {
    var lifecycle = contract.lifecycle();
    var details = contract.draft().intake();
    if (details == null) return List.of();
    var milestones = applyActual(details.milestones(), Kind.DELIVERY, actuals);
    var payments = applyActual(details.payments(), Kind.PAYMENT, actuals);
    var schedule = ContractTimeline.calculate(new ContractIntake.Schedule(lifecycle.signedOn(), milestones, payments));
    var result = new ArrayList<Node>();
    add(result, schedule.milestones(), details.milestones(), milestones, Kind.DELIVERY, lifecycle.status(), actuals, plans, today);
    add(result, schedule.payments(), details.payments(), milestones, Kind.PAYMENT, lifecycle.status(), actuals, plans, today);
    if (lifecycle.status() == ContractLifecycle.Status.COMPLETED || lifecycle.status() == ContractLifecycle.Status.TERMINATED) {
      var event = lifecycle.history().isEmpty() ? null : lifecycle.history().getLast();
      var label = lifecycle.status() == ContractLifecycle.Status.COMPLETED ? "合同完结确认" : "合同终止确认";
      result.add(new Node("closure", Kind.CLOSURE, label, null, lifecycle.effectiveOn(), null,
          event == null ? null : event.note(), mailuo.workbench.business.contracts.api.ContractFollowUp.State.CLOSED, null, null, false, null));
    } else if (lifecycle.status() == ContractLifecycle.Status.UNRECORDED) {
      result.add(new Node("status", Kind.STATUS, "确认当前履约状态", null, null, null, null,
          mailuo.workbench.business.contracts.api.ContractFollowUp.State.DATE_NEEDED, null, null, false, null));
    }
    return List.copyOf(result);
  }

  private static List<Clause> applyActual(List<Clause> rows, Kind kind, Map<String, Actual> actuals) {
    return rows.stream().map(row -> {
      var actual = actuals.get(nodeId(kind, row));
      return actual == null ? row : new Clause(row.text(), row.due(), row.source(), row.plannedOn(), actual.actualOn(), null,
          row.extensionMonths(), row.expectedOn());
    }).toList();
  }

  private static void add(List<Node> result, List<Clause> rows, List<Clause> registered, List<Clause> milestones,
      Kind kind, ContractLifecycle.Status lifecycle, Map<String, Actual> actuals, Map<String, Planned> plans, LocalDate today) {
    for (int index = 0; index < rows.size(); index++) {
      var row = rows.get(index);
      var original = registered.get(index);
      var id = nodeId(kind, row);
      var plan = plans.get(id);
      var actual = actuals.get(id);
      var schedule = plan == null ? row : new Clause(row.text(), row.due(), plan.evidence(), plan.plannedOn(), row.actualOn(), row.actualSource());
      var anchor = row.plannedOn() == null ? null : ContractTimeline.actualAcceptanceBasis(
          original, milestones, kind == Kind.DELIVERY ? milestones.get(index) : null);
      var anchorActual = anchor == null ? null : actuals.get(nodeId(Kind.DELIVERY, anchor));
      var deadlineChange = anchor == null ? null : new DeadlineChange(original.plannedOn(), row.plannedOn(),
          anchor.actualOn(), anchorActual == null ? anchor.actualSource() : anchorActual.evidence(), row.source());
      result.add(new Node(id, kind, row.text(), schedule.plannedOn(), row.actualOn(), schedule.source(),
          actual == null ? row.actualSource() : actual.evidence(), state(schedule, lifecycle, today), null, null, false,
          row.due(), row.plannedOn(), row.expectedOn(), deadlineChange));
    }
  }

  private static mailuo.workbench.business.contracts.api.ContractFollowUp.State state(Clause row, ContractLifecycle.Status lifecycle,
      LocalDate today) {
    if (row.actualOn() != null) return row.plannedOn() != null && row.actualOn().compareTo(row.plannedOn()) > 0
        ? mailuo.workbench.business.contracts.api.ContractFollowUp.State.LATE : mailuo.workbench.business.contracts.api.ContractFollowUp.State.RECORDED;
    if (lifecycle == ContractLifecycle.Status.COMPLETED) return mailuo.workbench.business.contracts.api.ContractFollowUp.State.EVIDENCE_NEEDED;
    if (lifecycle == ContractLifecycle.Status.TERMINATED) return mailuo.workbench.business.contracts.api.ContractFollowUp.State.STOPPED;
    if (row.plannedOn() == null) return mailuo.workbench.business.contracts.api.ContractFollowUp.State.DATE_NEEDED;
    int difference = LocalDate.parse(row.plannedOn()).compareTo(today);
    return difference == 0 ? mailuo.workbench.business.contracts.api.ContractFollowUp.State.DUE
        : difference < 0 ? mailuo.workbench.business.contracts.api.ContractFollowUp.State.OVERDUE
        : mailuo.workbench.business.contracts.api.ContractFollowUp.State.UPCOMING;
  }

  private static boolean actionable(Node node) {
    return switch (node.state()) {
      case UPCOMING, DUE, OVERDUE, DATE_NEEDED -> true;
      default -> false;
    };
  }

  private static String nodeId(Kind kind, Clause row) {
    return key(kind.name(), row.text(), Objects.toString(row.due(), ""), Objects.toString(row.source(), ""));
  }

  private static String key(String... values) {
    return UUID.nameUUIDFromBytes(String.join("\0", values).getBytes(StandardCharsets.UTF_8)).toString();
  }

  private LocalDate today() { return LocalDate.now(clock.withZone(zone)); }
}
