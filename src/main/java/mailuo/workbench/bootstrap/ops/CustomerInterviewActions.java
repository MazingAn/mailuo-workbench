package mailuo.workbench.bootstrap.ops;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import mailuo.workbench.business.crm.api.CrmPositionAccess;
import mailuo.workbench.business.crm.api.CustomerCard;
import mailuo.workbench.business.crm.api.CustomerCard.Type;
import mailuo.workbench.business.crm.application.CrmCustomers;
import mailuo.workbench.business.workforce.api.MarketFollowUp;
import mailuo.workbench.business.workforce.application.CustomerFollowUpHistory;
import mailuo.workbench.business.workforce.port.out.InterviewActionStore;
import mailuo.workbench.business.workforce.port.out.InterviewActionStore.Plan;
import mailuo.workbench.platform.directory.api.DirectoryQuery;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.task.application.WorkTasks;
import tools.jackson.databind.json.JsonMapper;

/** Requests run under the workstation writer; immutable record keys also survive a crash or lost response. */
public final class CustomerInterviewActions {
  public record Form(String requestId, String companyId, String subject, String outcome, String nextStep,
                     String contactName, String contactPhone, String contactEmail, String contactNotes,
                     String taskTitle, Instant dueAt) implements MarketFollowUp.StrictInput {
    public Form {
      if (contactName == null || contactName.isBlank() || taskTitle == null || taskTitle.isBlank() || dueAt == null)
        throw new IllegalArgumentException("请确认联系人姓名、待办事项和截止时间");
      contactName = contactName.strip();
      taskTitle = taskTitle.strip();
      contactPhone = clean(contactPhone);
      contactEmail = clean(contactEmail);
      contactNotes = clean(contactNotes);
      dueAt = dueAt.truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
    }
    private static String clean(String value) { return value == null || value.isBlank() ? null : value.strip(); }
  }

  public record Receipt(String customerId, String interviewId, String contactId, boolean contactCreated, String taskId, Instant dueAt) {}
  public record TaskSource(String taskId, String customerId, String interviewId, String customerName, String subject) {}
  private final CrmCustomers customers;
  private final CrmPositionAccess access;
  private final CustomerFollowUpHistory history;
  private final WorkTasks tasks;
  private final DirectoryQuery directory;
  private final InterviewActionStore actions;
  private final JsonMapper json;

  public CustomerInterviewActions(CrmCustomers customers, CrmPositionAccess access, CustomerFollowUpHistory history,
      WorkTasks tasks, DirectoryQuery directory, InterviewActionStore actions, JsonMapper json) {
    this.customers = customers;
    this.access = access;
    this.history = history;
    this.tasks = tasks;
    this.directory = directory;
    this.actions = actions;
    this.json = json;
  }

  public Receipt confirm(Actor actor, String customerId, Form form) {
    var interview = new MarketFollowUp.Input(customerId, form.requestId(), form.subject(), form.outcome(), form.nextStep(), null);
    var subject = interviewCustomer(actor, customerId);
    var signature = signature(customerId, form);
    var plan = actions.find(actor.employeeId(), form.requestId()).orElseGet(() -> {
      var companyId = form.companyId() == null ? (subject.type() == Type.COMPANY ? subject.id() : subject.companyId()) : form.companyId();
      if (companyId == null) throw new IllegalArgumentException("请选择新联系人的归口单位");
      var company = customers.requireReadable(actor, companyId);
      if (!subject.enabled() || company.type() != Type.COMPANY || !company.enabled())
        throw new IllegalStateException("请核对访谈对象及启用的归口单位");
      access.requireMaintain(actor, company.organizationId(), Type.PERSON);
      var existing = matchContact(actor, company.id(), form);
      var contactId = existing.map(CustomerCard::id).orElseGet(CustomerInterviewActions::newId);
      var planContact = contact(form, company.id(), company.organizationId(), contactId);
      existing.ifPresent(card -> verifyContact(card, planContact));
      var taskOrg = directory.homeOrganizationOf(actor.employeeId()).orElse(subject.organizationId());
      var taskId = newId();
      tasks.prepareCreation(actor, taskId, form.taskTitle(), null, actor.employeeId(), taskOrg, form.dueAt());
      return actions.reserve(actor.employeeId(), form.requestId(), new Plan(signature, customerId, company.id(),
          contactId, existing.isEmpty(), company.organizationId(), taskId, taskOrg, newId(), null));
    });
    if (!signature.equals(plan.signature())) throw new IllegalStateException("同一确认编号已用于其他访谈内容");
    if (plan.interviewId() != null) return receipt(actor, plan, plan.interviewId());

    var company = customers.requireReadable(actor, plan.companyId());
    if (!subject.enabled() || !company.enabled() || !company.organizationId().equals(plan.contactOrg()))
      throw new IllegalStateException("客户档案已变更，请重新核对访谈");
    access.requireMaintain(actor, plan.contactOrg(), Type.PERSON);
    tasks.prepareCreation(actor, plan.taskId(), form.taskTitle(), null, actor.employeeId(), plan.taskOrg(), form.dueAt());
    var requested = contact(form, plan.companyId(), plan.contactOrg(), plan.contactId());
    if (plan.newContact()) customers.create(actor, requested, "interview:" + plan.interviewRequest());
    verifyContact(customers.requireReadable(actor, plan.contactId()), requested);
    tasks.create(actor, plan.taskId(), form.taskTitle(), null, actor.employeeId(), plan.taskOrg(), form.dueAt());
    var row = history.record(actor, new MarketFollowUp.Input(customerId, plan.interviewRequest(),
        interview.subject(), interview.outcome(), interview.nextStep(), null));
    var result = receipt(actor, plan, row.id());
    actions.finish(actor.employeeId(), form.requestId(), row.id());
    return result;
  }

  public Optional<Receipt> saved(Actor actor, String customerId, String requestId) {
    interviewCustomer(actor, customerId);
    return actions.find(actor.employeeId(), requestId)
        .filter(p -> customerId.equals(p.customerId()) && p.interviewId() != null)
        .map(p -> receipt(actor, p, p.interviewId()));
  }

  public Optional<Receipt> forInterview(Actor actor, String customerId, String interviewId) {
    interviewCustomer(actor, customerId);
    return actions.confirmedInterview(actor.employeeId(), customerId, interviewId)
        .map(plan -> receipt(actor, plan, interviewId));
  }

  public List<TaskSource> taskSources(Actor actor, List<String> taskIds) {
    if (taskIds == null || taskIds.size() > 100 || taskIds.stream().anyMatch(
        id -> id == null || id.isBlank() || id.length() > 256))
      throw new IllegalArgumentException("每次最多查询 100 个有效待办编号");
    var readable = tasks.readableIds(actor, Set.copyOf(taskIds));
    var linked = actions.confirmedForTasks(readable);
    var customerIds = linked.stream().map(InterviewActionStore.InterviewTask::customerId).collect(Collectors.toSet());
    var names = customers.maintainedCustomerNames(actor, customerIds);
    return linked.stream().filter(link -> names.containsKey(link.customerId()))
        .map(link -> new TaskSource(link.taskId(), link.customerId(), link.interviewId(),
            names.get(link.customerId()), link.subject())).toList();
  }

  private CustomerCard interviewCustomer(Actor actor, String id) {
    var card = customers.requireReadable(actor, id);
    access.requireMaintain(actor, card.organizationId(), card.type());
    return card;
  }

  private Receipt receipt(Actor actor, Plan plan, String interviewId) {
    var row = history.detail(actor, plan.customerId(), interviewId);
    customers.requireReadable(actor, plan.companyId());
    var contact = customers.requireReadable(actor, plan.contactId());
    var task = tasks.read(actor, plan.taskId());
    if (!actor.employeeId().equals(row.recordedBy()) || !Objects.equals(contact.companyId(), plan.companyId()) || task.dueAt() == null)
      throw new IllegalStateException("登记结果已变更，请核对原访谈、联系人和待办");
    return new Receipt(row.customerId(), row.id(), contact.id(), plan.newContact(), task.id(), task.dueAt());
  }

  private Optional<CustomerCard> matchContact(Actor actor, String companyId, Form form) {
    CustomerCard match = null;
    for (int offset = 0; ; offset += 100) {
      var page = customers.search(actor, form.contactName(), offset, 100, Type.PERSON, null, companyId, false);
      for (var candidate : page.items()) {
        if (!CustomerCard.lookupKey(candidate.name()).equals(CustomerCard.lookupKey(form.contactName()))) continue;
        if (match != null) throw new IllegalStateException("归口单位有多位同名联系人，请先在联系人档案核对身份");
        match = candidate;
      }
      if (!page.hasMore()) return Optional.ofNullable(match);
    }
  }

  private static void verifyContact(CustomerCard saved, CustomerCard requested) {
    if (!saved.enabled() || !Objects.equals(saved.companyId(), requested.companyId())
        || !CustomerCard.lookupKey(saved.name()).equals(CustomerCard.lookupKey(requested.name()))
        || differs(requested.phone(), saved.phone()) || differs(requested.email(), saved.email())
        || differs(requested.notes(), saved.notes()))
      throw new IllegalStateException("同名联系人资料不一致，请核对档案后再确认");
  }

  private static boolean differs(String requested, String saved) { return requested != null && !requested.equals(saved); }

  private static CustomerCard contact(Form form, String companyId, String org, String id) {
    return new CustomerCard(id, form.contactName(), org, null, null, form.contactPhone(), form.contactEmail(),
        form.contactNotes(), true, 0, Type.PERSON, companyId);
  }

  private static String newId() { return UUID.randomUUID().toString(); }

  private String signature(String customerId, Form form) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(new Object[]{customerId, form})));
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException(impossible);
    }
  }
}
