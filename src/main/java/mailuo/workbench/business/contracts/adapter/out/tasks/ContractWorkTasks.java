package mailuo.workbench.business.contracts.adapter.out.tasks;

import java.time.Clock;
import mailuo.workbench.business.contracts.api.ContractFile.State;
import mailuo.workbench.business.contracts.api.ContractFollowUp.Kind;
import mailuo.workbench.business.contracts.api.ContractFollowUp.Node;
import mailuo.workbench.business.contracts.application.ContractFollowUps;
import mailuo.workbench.business.contracts.application.ContractFollowUps.Assignee;
import mailuo.workbench.business.contracts.application.ContractManagement;
import mailuo.workbench.platform.directory.api.DirectoryQuery;
import mailuo.workbench.platform.task.api.BusinessReminders;

public final class ContractWorkTasks implements ContractFollowUps.Tasks {
  private final ContractManagement access;
  private final DirectoryQuery directory;
  private final BusinessReminders tasks;
  private final Clock clock;
  private final String financePosition;

  public ContractWorkTasks(ContractManagement access, DirectoryQuery directory, BusinessReminders tasks, Clock clock, String financePosition) {
    this.access = access;
    this.directory = directory;
    this.tasks = tasks;
    this.clock = clock;
    this.financePosition = financePosition;
  }

  @Override public Assignee assignee(State contract, Node node) {
    if (node.kind() == Kind.PAYMENT && node.plannedOn() != null
        && node.state() != mailuo.workbench.business.contracts.api.ContractFollowUp.State.EVIDENCE_NEEDED) return finance(contract);
    var data = contract.draft().intake();
    if (data == null || data.recordedBy() == null || contract.organizationId() == null) return null;
    var employee = data.recordedBy();
    var org = contract.organizationId();
    return !directory.unavailableForWork(employee) && isWorkingIn(employee, org)
        && access.canReceiveDeliveryFollowUp(employee, org) ? new Assignee(employee, org) : null;
  }

  private Assignee finance(State contract) {
    if (financePosition == null || financePosition.isBlank()) return null;
    var position = directory.findPosition(financePosition.strip()).orElse(null);
    if (position == null) return null;
    var now = clock.instant();
    var org = position.organizationId();
    var eligible = directory.workingPeopleIn(org, now, "").stream()
        .filter(person -> directory.appointmentsAt(person.id(), now).stream().anyMatch(assignment -> position.id().equals(assignment.positionId())))
        .filter(person -> access.canReceivePaymentFollowUp(person.id(), contract.record().id(), contract.draft().revision()))
        .toList();
    if (eligible.size() == 1) return new Assignee(eligible.getFirst().id(), org);
    var manager = directory.findOrganization(org).map(DirectoryQuery.Organization::managerPersonId).orElse(null);
    return eligible.stream().filter(person -> person.id().equals(manager))
        .map(person -> new Assignee(person.id(), org)).findFirst().orElse(null);
  }

  private boolean isWorkingIn(String person, String org) {
    return directory.homeOrganizationOf(person).filter(org::equals).isPresent()
        || directory.appointmentsAt(person, clock.instant()).stream().anyMatch(appointment -> org.equals(appointment.organizationId()));
  }

  @Override public boolean isOpen(String taskId) { return tasks.reminderOpen(taskId); }
  @Override public boolean dismissed(String taskId) { return tasks.reminderDismissed(taskId); }
  @Override public boolean isOwner(String taskId, String employee) { return tasks.ownsTask(taskId, employee); }
  @Override public void resolve(String taskId) { tasks.resolveBusinessReminder(taskId); }
  @Override public void ensure(String taskId, String title, Assignee assignee) {
    tasks.ensureBusinessReminder(taskId, title, assignee.employee(), assignee.organization());
  }
}
