package mailuo.workbench.platform.task.application;

import static mailuo.workbench.platform.task.domain.WorkTask.REMINDER_CREATOR;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import mailuo.workbench.platform.directory.api.DirectoryQuery;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.ResourceAccess;
import mailuo.workbench.platform.task.api.ProjectWorkItems;
import mailuo.workbench.platform.task.api.TaskReferences;
import mailuo.workbench.platform.task.domain.WorkTask;
import mailuo.workbench.platform.task.port.out.WorkTaskStore;

public final class WorkTasks implements TaskReferences, mailuo.workbench.platform.task.api.BusinessReminders, ProjectWorkItems {
  public static final class Forbidden extends RuntimeException {
    public Forbidden() {
      super("没有执行此项任务操作的权限");
    }
  }

  public static final class Missing extends RuntimeException {
    public Missing() {
      super("任务不存在");
    }
  }

  public record ByPerson(List<WorkTask> active, List<WorkTask> history) {}

  private final WorkTaskStore store;
  private final DirectoryQuery directory;
  private final Clock clock;
  private final ResourceAccess access;

  public WorkTasks(
      WorkTaskStore store,
      DirectoryQuery directory,
      Clock clock,
      ResourceAccess access) {
    this.store = store;
    this.directory = directory;
    this.clock = clock;
    this.access = access;
  }

  public ByPerson forPerson(Actor reader, String personId) {
    var employee = person(personId);
    var active = new ArrayList<WorkTask>();
    var past = new ArrayList<WorkTask>();
    for (var task : store.ownedAtAnyTime(employee)) {
      if (!reader.employeeId().equals(employee)
          && !canRead(reader, task.organizationId(), task.ownerId()))
        continue;
      if (task.status() == WorkTask.Status.IN_PROGRESS && task.filing() == WorkTask.Filing.INBOX
          && task.ownerId().equals(employee))
        active.add(task);
      else past.add(task);
    }
    return new ByPerson(List.copyOf(active), List.copyOf(past));
  }

  /** 离职交接必须核对完整未完任务，授权由调用该用例的组合服务逐条判定。 */
  public List<WorkTask> openOwnedBy(String employeeId) {
    return store.ownedAtAnyTime(employeeId).stream()
        .filter(t -> t.ownerId().equals(employeeId) && t.status() == WorkTask.Status.IN_PROGRESS)
        .toList();
  }

  public WorkTask create(
      Actor actor, String id, String title, String sopId, String ownerId, String organizationId) {
    return create(actor, id, title, sopId, ownerId, organizationId, null);
  }

  public WorkTask create(Actor actor, String id, String title, String sopId, String ownerId,
      String organizationId, Instant dueAt) {
    var requested = prepareCreation(actor, id, title, sopId, ownerId, organizationId, dueAt);
    return creationResult(actor, requested, store.create(requested));
  }

  public WorkTask read(Actor actor, String id) {
    var result = store.find(id).orElseThrow(Missing::new);
    if (!actor.employeeId().equals(result.ownerId()) && !canRead(actor, result.organizationId(), result.ownerId()))
      throw new Forbidden();
    return result;
  }

  @Override public Item create(String projectId, String requestId, String title, String guidance, String acceptanceCriteria,
      String actorId, String ownerId, String organizationId, Source source) {
    var project = text(projectId, "项目编号", 256);
    var key = text(requestId, "来源编号", 256);
    if (source == null || source.documentVersion() < 1 || !key.equals(source.sourceKey()))
      throw new IllegalArgumentException("任务须绑定已确认的项目资料版本和来源编号");
    var checkedSource = new Source(source.documentVersion(), text(source.documentTitle(), "资料标题", 160),
        key, text(source.sourceTitle(), "来源标题", 160), text(source.sourceText(), "来源内容", 10000),
        source.parentTaskId(), source.parentDocumentVersion());
    var confirmer = text(actorId, "确认人", 256);
    var owner = person(ownerId);
    requireAvailable(owner);
    var org = organization(organizationId);
    var at = now();
    var task = WorkTask.create(projectTaskId(project, key), text(title, "任务名称", 160), null, confirmer, owner,
        org, at, null, project);
    return store.createProjectTask(task, new Item(task.id(), project, task.title(), text(guidance, "办理指引", 3000),
        text(acceptanceCriteria, "验收标准", 3000), owner, org, checkedSource, State.IN_PROGRESS, task.version(),
        List.of(new Entry(State.IN_PROGRESS, confirmer, "", at)), at, at));
  }

  private static String projectTaskId(String projectId, String key) {
    var identity = projectId.length() + ":" + projectId + key;
    try {
      var hash = MessageDigest.getInstance("SHA-256").digest(identity.getBytes(StandardCharsets.UTF_8));
      return WorkTask.PROJECT_TASK_PREFIX + HexFormat.of().formatHex(hash);
    } catch (NoSuchAlgorithmException unsupported) {
      throw new IllegalStateException(unsupported);
    }
  }

  @Override public List<Item> list(String projectId) {
    return store.projectTasks(text(projectId, "项目编号", 256));
  }

  @Override public Optional<Item> find(String id) {
    return store.projectTask(text(id, "任务编号", 256));
  }

  @Override public Item submit(String id, long expectedVersion, String actorId, String evidence) {
    var item = projectTask(id, expectedVersion);
    if (!item.ownerId().equals(actorId)) throw new Forbidden();
    if (item.state() != State.IN_PROGRESS && item.state() != State.RETURNED)
      throw new IllegalStateException("只有办理中或已退回的任务可以提交核查");
    return store.changeProjectTask(item, new Entry(State.IN_REVIEW, actorId, text(evidence, "办理证据", 10000), now()));
  }

  @Override public Item review(String id, long expectedVersion, String actorId, boolean passed, String note) {
    var item = projectTask(id, expectedVersion);
    var reviewer = text(actorId, "核查人", 256);
    if (item.ownerId().equals(reviewer)) throw new IllegalStateException("经办人不能核查自己的任务");
    if (item.state() != State.IN_REVIEW) throw new IllegalStateException("只有待核查的任务可以核查");
    return store.changeProjectTask(item, new Entry(passed ? State.PASSED : State.RETURNED, reviewer,
        text(note, "核查意见", 10000), now()));
  }

  private Item projectTask(String id, long expectedVersion) {
    if (expectedVersion < 1) throw new IllegalArgumentException("请提供有效的任务版本");
    var item = find(id).orElseThrow(Missing::new);
    if (item.version() != expectedVersion) throw new IllegalStateException("任务已改变，请刷新后重试");
    return item;
  }

  /** Internal integration for checked business assignments. No HTTP endpoint exposes system authorship. */
  public void ensureBusinessReminder(String id, String title, String ownerId, String organizationId) {
    requireOrdinaryId(text(id, "任务编号", 256));
    if (store.find(id).isPresent()) return;
    person(ownerId);
    requireAvailable(ownerId);
    organization(organizationId);
    if (!worksIn(ownerId, organizationId)) throw new Forbidden();
    store.create(WorkTask.create(text(id, "任务编号", 256), text(title, "任务名称", 500),
        null, REMINDER_CREATOR, ownerId, organizationId, now()));
  }

  public boolean reminderOpen(String id) {
    return store.find(id).filter(task -> task.status() == WorkTask.Status.IN_PROGRESS
        && task.filing() == WorkTask.Filing.INBOX).isPresent();
  }

  @Override public boolean reminderDismissed(String id) {
    return store.find(id).filter(task -> REMINDER_CREATOR.equals(task.creatorId()))
        .filter(task -> task.filing() != WorkTask.Filing.INBOX || task.status() == WorkTask.Status.EXPIRED
            || task.history().stream().anyMatch(event -> event.type() == WorkTask.Change.COMPLETED
                && !REMINDER_CREATOR.equals(event.actorId()))).isPresent();
  }

  public boolean ownsTask(String id, String employee) {
    return store.find(id).filter(task -> task.ownerId().equals(employee)).isPresent();
  }

  public void resolveBusinessReminder(String id) {
    var current = store.find(id);
    while (current.isPresent()) {
      var task = current.get();
      if (!REMINDER_CREATOR.equals(task.creatorId()) || task.status() != WorkTask.Status.IN_PROGRESS) return;
      try {
        store.saveChange(task.complete(REMINDER_CREATOR, now()), task.version());
        return;
      } catch (IllegalStateException conflict) {
        current = store.find(id);
        if (current.isPresent() && current.get().version() == task.version()) throw conflict;
      }
    }
  }

  public WorkTask readCreation(
      Actor actor, String id, String title, String sopId, String ownerId, String organizationId) {
    var requested = prepareCreation(actor, id, title, sopId, ownerId, organizationId, null);
    return creationResult(actor, requested, read(actor, requested.id()));
  }

  public WorkTask prepareCreation(Actor actor, String id, String title, String sopId, String ownerId,
      String organizationId, Instant dueAt) {
    var taskId = text(id, "任务编号", 256);
    requireOrdinaryId(taskId);
    var owner = text(ownerId, "负责人", 256);
    var org = text(organizationId, "主责部门", 256);
    if (!actor.employeeId().equals(owner)) {
      requireManage(actor, org, owner);
      requireManage(actor, directory.homeOrganizationOf(owner).orElse(null), owner);
    }
    person(owner);
    requireAvailable(owner);
    organization(org);
    if (!actor.superAdmin()
        && actor.employeeId().equals(owner)
        && !worksIn(owner, org))
      requireManage(actor, org, null);
    var sop = sopId == null || sopId.isBlank() ? null : text(sopId, "SOP 编号", 256);
    return WorkTask.create(
            taskId,
            text(title, "任务名称", 500),
            sop,
            actor.employeeId(),
            owner,
            org,
            now(), dueAt);
  }

  private WorkTask creationResult(Actor actor, WorkTask requested, WorkTask result) {
    if (!result.sameCreation(requested)) throw new IllegalStateException("任务编号已被另一次创建使用");
    if (!actor.employeeId().equals(result.ownerId())
        && !canRead(actor, result.organizationId(), result.ownerId())) throw new Forbidden();
    return result;
  }

  public boolean canManage(Actor actor, String org, String person) {
    return access.permits(actor, "tasks.manage", org, person)
        || access.permits(actor, "directory.manage", org, person);
  }

  public boolean canRead(Actor actor, String org, String person) {
    return canManage(actor, org, person) || access.permits(actor, "tasks.read", org, person)
        || access.permits(actor, "directory.read", org, person);
  }

  @Override public Set<String> readableIds(Actor actor, Set<String> taskIds) {
    if (taskIds.isEmpty()) return Set.of();
    return store.assignments(taskIds).stream()
        .filter(task -> actor.employeeId().equals(task.ownerId()) || canRead(actor, task.organizationId(), task.ownerId()))
        .map(WorkTaskStore.Assignment::id).collect(Collectors.toUnmodifiableSet());
  }

  private void requireManage(Actor actor, String org, String person) {
    if (!canManage(actor, org, person)) throw new Forbidden();
  }

  private boolean worksIn(String personId, String org) {
    return directory.homeOrganizationOf(personId).filter(org::equals).isPresent()
        || directory.appointmentsAt(personId, clock.instant()).stream().anyMatch(a -> a.organizationId().equals(org));
  }

  public WorkTask transfer(Actor actor, String id, Long version, String ownerId) {
    var current = editable(actor, id, version);
    var owner = person(ownerId);
    if (!current.ownerId().equals(actor.employeeId()) || !worksIn(owner, current.organizationId()))
      requireManage(actor, directory.homeOrganizationOf(owner).orElse(null), owner);
    requireAvailable(owner);
    return save(current, current.transfer(actor.employeeId(), owner, now()));
  }

  public WorkTask move(Actor actor, String id, Long version, String organizationId) {
    var current = editable(actor, id, version);
    requireManage(actor, organizationId, null);
    return save(current, current.move(actor.employeeId(), organization(organizationId), now()));
  }

  public WorkTask complete(Actor actor, String id, Long version) {
    var current = editable(actor, id, version);
    if (actor.employeeId().equals(current.ownerId())) current.requireInbox();
    return save(current, current.complete(actor.employeeId(), now()));
  }

  public WorkTask expire(Actor actor, String id, Long version) {
    var current = personal(actor, id, version);
    return save(current, current.expire(actor.employeeId(), now()));
  }

  public WorkTask archive(Actor actor, String id, Long version) {
    var current = personal(actor, id, version);
    return save(current, current.archive(actor.employeeId(), now()));
  }

  public WorkTask delete(Actor actor, String id, Long version) {
    var current = personal(actor, id, version);
    return save(current, current.delete(actor.employeeId(), now()));
  }

  public WorkTask restore(Actor actor, String id, Long version) {
    var current = personal(actor, id, version);
    return save(current, current.restore(actor.employeeId(), now()));
  }

  public WorkTask reopen(Actor actor, String id, Long version) {
    var current = personal(actor, id, version);
    return save(current, current.reopen(actor.employeeId(), now()));
  }

  private WorkTask editable(Actor actor, String id, Long version) {
    var task = store.find(text(id, "任务编号", 256)).orElseThrow(Missing::new);
    if (!actor.employeeId().equals(task.ownerId()))
      requireManage(actor, task.organizationId(), task.ownerId());
    return checkVersion(task, version);
  }

  private WorkTask personal(Actor actor, String id, Long version) {
    var task = store.find(text(id, "任务编号", 256)).orElseThrow(Missing::new);
    if (!actor.employeeId().equals(task.ownerId())) throw new Forbidden();
    return checkVersion(task, version);
  }

  private static WorkTask checkVersion(WorkTask task, Long version) {
    if (task.projectId() != null) throw new IllegalStateException("请在所属项目中办理及核查此任务");
    if (version == null || version < 1) throw new IllegalArgumentException("请提供有效的任务版本");
    if (version != task.version()) throw new IllegalStateException("任务已改变，请刷新后重试");
    return task;
  }

  private static void requireOrdinaryId(String id) {
    if (id.startsWith(mailuo.workbench.platform.task.api.MeetingWorkItems.PREFIX))
      throw new IllegalArgumentException("会议任务编号由会议确认流程生成");
    if (id.startsWith(WorkTask.PROJECT_TASK_PREFIX)) throw new IllegalArgumentException("项目任务编号由项目办理流程生成");
  }

  private WorkTask save(WorkTask current, WorkTask next) {
    store.saveChange(next, current.version());
    return next;
  }

  private String person(String value) {
    String id = text(value, "员工编号", 256);
    if (directory.findPerson(id).isEmpty()) throw new IllegalArgumentException("员工不存在");
    return id;
  }

  private void requireAvailable(String personId) {
    if (directory.unavailableForWork(personId))
      throw new IllegalStateException("正在办理离职或已离职的员工不能接收任务");
  }

  private String organization(String value) {
    String id = text(value, "主责部门", 256);
    if (directory.findOrganization(id).isEmpty()) throw new IllegalArgumentException("主责部门不存在");
    return id;
  }

  private static String text(String value, String label, int max) {
    if (value == null || value.isBlank() || value.strip().length() > max)
      throw new IllegalArgumentException(label + "须填写，最多 " + max + " 个字符");
    return value.strip();
  }

  private Instant now() {
    return Instant.ofEpochMilli(clock.millis());
  }
}
