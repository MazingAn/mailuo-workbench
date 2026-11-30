package mailuo.workbench.bootstrap.ops;

import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import mailuo.workbench.platform.directory.api.DirectoryQuery.Appointment;
import mailuo.workbench.platform.directory.application.DirectoryAccess;
import mailuo.workbench.platform.directory.domain.EmployeeProfile.EmploymentStatus;
import mailuo.workbench.platform.directory.port.out.DirectoryAdminStore;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.application.AccessControl;
import mailuo.workbench.platform.identity.port.out.AccountAdminStore;
import mailuo.workbench.platform.identity.port.out.AccountAdminStore.AccountSummary;
import mailuo.workbench.platform.task.application.WorkTasks;
import mailuo.workbench.platform.task.domain.WorkTask;
import org.springframework.stereotype.Component;

@Component
public final class EmployeeOffboarding {
  private final DirectoryAdminStore directory;
  private final AccountAdminStore accounts;
  private final DirectoryAdminOperations operations;
  private final WorkTasks tasks;
  private final DirectoryAccess policy;
  private final AccessControl access;
  private final WorkstationDirectoryWriter writer;
  private final Clock clock;

  public EmployeeOffboarding(
      DirectoryAdminStore directory,
      AccountAdminStore accounts,
      DirectoryAdminOperations operations,
      WorkTasks tasks,
      AccessControl access,
      WorkstationDirectoryWriter writer,
      Clock clock) {
    this.directory = directory;
    this.accounts = accounts;
    this.operations = operations;
    this.tasks = tasks;
    this.policy = new DirectoryAccess(directory, access);
    this.access = access;
    this.writer = writer;
    this.clock = clock;
  }

  public record Task(String id, String title, String organizationId, long version) {}

  public record Recipient(String id, String displayName) {}

  public record Preview(
      String planVersion, boolean accountEnabled, long appointmentCount,
      long futureAppointmentCount, List<Task> tasks, List<Recipient> recipients) {}

  public record Transfer(String taskId, Long version, String recipientId) {}

  private record Plan(
      String version, Instant effectiveAt, boolean started, boolean accountEnabled,
      List<Appointment> periods, List<WorkTask> tasks) {}

  public Preview preview(Actor actor, String personId) {
    var plan = plan(actor, personId);
    long active = plan.periods().stream().filter(a -> a.effectiveFrom().isBefore(plan.effectiveAt())).count();
    var recipients = plan.tasks().isEmpty() ? List.<Recipient>of() : operations.snapshot().people().stream()
        .filter(p -> p.enabled() == Boolean.TRUE && !p.id().equals(personId))
        .filter(p -> access.permits(actor, "directory.manage", p.profile().homeOrganizationId(), p.id()))
        .filter(p -> p.profile().employmentStatus() != EmploymentStatus.LEFT
            && directory.offboardingStartedAt(p.id()).isEmpty())
        .map(p -> new Recipient(p.id(), p.displayName()))
        .toList();
    return new Preview(plan.version(), plan.accountEnabled(), active, plan.periods().size() - active,
        plan.tasks().stream().map(t -> new Task(t.id(), t.title(), t.organizationId(), t.version())).toList(),
        recipients);
  }

  public void complete(Actor actor, String personId, String version, List<Transfer> transfers) {
    writer.run(() -> {
      var plan = plan(actor, personId);
      if (!plan.version().equals(version))
        throw new IllegalStateException("员工账号或任职已发生变化，请重新预览离职交接");
      var assignments = validateTransfers(actor, personId, plan.tasks(), transfers);
      if (!plan.started() && !plan.accountEnabled() && plan.periods().isEmpty()
          && plan.tasks().isEmpty()
          && directory.findEmployeeProfile(personId).orElseThrow().employmentStatus()
              == EmploymentStatus.LEFT) return;

      // 在跨文档写入前保存有效时间。异常后可继续剩余步骤，已转交的任务不会再次移交。
      if (!plan.started()) directory.startOffboarding(personId, plan.effectiveAt());
      if (plan.accountEnabled()) operations.setEnabled(personId, false);
      for (var task : plan.tasks()) {
        var assignment = assignments.get(task.id());
        tasks.transfer(actor, task.id(), assignment.version(), assignment.recipientId());
      }
      for (var period : plan.periods()) {
        if (period.effectiveFrom().isBefore(plan.effectiveAt())) {
          operations.revise(actor.employeeId(), personId, period.positionId(), period.effectiveFrom(),
              period.positionId(), period.effectiveFrom(), plan.effectiveAt());
        } else {
          operations.revoke(actor.employeeId(), personId, period.positionId(), period.effectiveFrom());
        }
      }
      directory.finishOffboarding(personId);
    });
  }

  private Plan plan(Actor actor, String personId) {
    if (personId == null || personId.isBlank()) throw new IllegalArgumentException("请选择员工");
    policy.person(actor, "directory.manage", personId);
    policy.person(actor, "accounts.manage", personId);
    var account = accounts.accountSummary(personId);
    if (actor.employeeId().equals(personId) || account.filter(AccountSummary::superAdmin).isPresent())
      throw new IllegalStateException("不能为当前管理员或超级管理员办理离职");
    boolean enabled = account.filter(AccountSummary::enabled).isPresent();
    var roster = directory.roster(personId);
    var startedAt = directory.offboardingStartedAt(personId);
    var cutoff = startedAt.orElseGet(() -> Instant.ofEpochMilli(clock.millis()));
    var periods = roster.periods().stream()
        .filter(a -> a.effectiveUntil() == null || a.effectiveUntil().isAfter(cutoff))
        .toList();
    for (var period : periods)
      policy.organization(actor, "directory.manage", period.organizationId());
    var openTasks = tasks.openOwnedBy(personId);
    for (var task : openTasks)
      access.require(actor, "directory.manage", task.organizationId(), personId);
    var version = roster.version() + ":" + account.map(a -> a.username() + ":" + a.enabled()).orElse("-")
        + ":" + startedAt.map(Instant::toString).orElse("-");
    return new Plan(version, cutoff, startedAt.isPresent(), enabled, periods, openTasks);
  }

  private java.util.Map<String, Transfer> validateTransfers(
      Actor actor, String personId, List<WorkTask> tasks, List<Transfer> transfers) {
    var byId = tasks.stream().collect(Collectors.toMap(WorkTask::id, t -> t));
    var assignments = new HashMap<String, Transfer>();
    if (transfers == null || transfers.size() != byId.size())
      throw new IllegalStateException("未完任务清单已改变或交接不完整，请重新预览并指定所有接手人");
    for (var assignment : transfers) {
      if (assignment == null) throw new IllegalArgumentException("请提供有效的任务交接");
      var task = byId.get(assignment.taskId());
      if (task == null || !Objects.equals(assignment.version(), task.version()))
        throw new IllegalStateException("未完任务已经改变，请重新预览离职交接");
      if (assignments.putIfAbsent(task.id(), assignment) != null)
        throw new IllegalArgumentException("每个任务只能选择一个接手人");
      var recipient = assignment.recipientId();
      if (recipient == null || recipient.isBlank() || recipient.equals(personId))
        throw new IllegalArgumentException("请为每个任务选择另一位接手员工");
      policy.person(actor, "directory.manage", recipient);
      if (directory.unavailableForWork(recipient)
          || accounts.accountSummary(recipient).filter(AccountSummary::enabled).isEmpty())
        throw new IllegalStateException("接手员工须有已启用的账号且未办理离职");
    }
    return assignments;
  }
}
