package mailuo.workbench.platform.task.domain;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public record WorkTask(
    String id,
    String title,
    String sopId,
    String creatorId,
    String ownerId,
    String organizationId,
    Status status,
    Filing filing,
    Instant createdAt,
    Instant updatedAt,
    Instant completedAt,
    Instant dueAt,
    long version,
    List<Event> history,
    String projectId) {
  public static final String REMINDER_CREATOR = "system:work-reminder";
  public static final String PROJECT_TASK_PREFIX = "project-work:";

  public enum Status {
    IN_PROGRESS,
    COMPLETED,
    EXPIRED
  }

  public enum Filing {
    INBOX,
    ARCHIVED,
    DELETED
  }

  public enum Change {
    CREATED,
    SUBMITTED_FOR_REVIEW,
    REVIEW_RETURNED,
    TRANSFERRED,
    MOVED,
    COMPLETED,
    EXPIRED,
    ARCHIVED,
    DELETED,
    RESTORED,
    REOPENED
  }

  public record Event(
      Change type,
      String actorId,
      String fromOwnerId,
      String toOwnerId,
      String fromOrganizationId,
      String toOrganizationId,
      Instant at) {}

  public WorkTask {
    if (filing == null) filing = Filing.INBOX;
    history = List.copyOf(history);
  }

  public static WorkTask create(
      String id,
      String title,
      String sopId,
      String creator,
      String owner,
      String organization,
      Instant at) {
    return create(id, title, sopId, creator, owner, organization, at, null);
  }

  public static WorkTask create(String id, String title, String sopId, String creator, String owner,
      String organization, Instant at, Instant dueAt) {
    return create(id, title, sopId, creator, owner, organization, at, dueAt, null);
  }

  public static WorkTask create(String id, String title, String sopId, String creator, String owner,
      String organization, Instant at, Instant dueAt, String projectId) {
    var event = new Event(Change.CREATED, creator, null, owner, null, organization, at);
    return new WorkTask(
        id,
        title,
        sopId,
        creator,
        owner,
        organization,
        Status.IN_PROGRESS,
        Filing.INBOX,
        at,
        at,
        null,
        dueAt,
        1,
        List.of(event), projectId);
  }

  public String getProjectId() { return projectId; }

  public boolean sameCreation(WorkTask requested) {
    var initial = history.getFirst();
    return creatorId.equals(requested.creatorId)
        && Objects.equals(projectId, requested.projectId)
        && title.equals(requested.title)
        && Objects.equals(sopId, requested.sopId)
        && Objects.equals(dueAt, requested.dueAt)
        && initial.toOwnerId.equals(requested.ownerId)
        && initial.toOrganizationId.equals(requested.organizationId);
  }

  /** 原始创建回执供后续 SOP 步骤使用，即使任务已转交或完结。 */
  public WorkTask creationReceipt() {
    if (version == 1) return this;
    var first = history.getFirst();
    return create(id, title, sopId, creatorId, first.toOwnerId(), first.toOrganizationId(), createdAt, dueAt, projectId);
  }

  public WorkTask transfer(String actor, String nextOwner, Instant at) {
    requireOpen();
    if (ownerId.equals(nextOwner)) throw new IllegalArgumentException("请选择另一位接手员工");
    return change(Change.TRANSFERRED, actor, nextOwner, organizationId, status, Filing.INBOX, at);
  }

  public WorkTask move(String actor, String nextOrganization, Instant at) {
    requireOpen();
    if (organizationId.equals(nextOrganization)) throw new IllegalArgumentException("请选择另一个主责部门");
    return change(Change.MOVED, actor, ownerId, nextOrganization, status, filing, at);
  }

  public WorkTask complete(String actor, Instant at) {
    requireOpen();
    return change(Change.COMPLETED, actor, ownerId, organizationId, Status.COMPLETED, filing, at);
  }

  public WorkTask expire(String actor, Instant at) {
    requireOpen();
    requireInbox();
    return change(Change.EXPIRED, actor, ownerId, organizationId, Status.EXPIRED, filing, at);
  }

  public WorkTask archive(String actor, Instant at) {
    requireInbox();
    return change(Change.ARCHIVED, actor, ownerId, organizationId, status, Filing.ARCHIVED, at);
  }

  public WorkTask delete(String actor, Instant at) {
    if (filing == Filing.DELETED) throw new IllegalStateException("待办已在回收站");
    return change(Change.DELETED, actor, ownerId, organizationId, status, Filing.DELETED, at);
  }

  public WorkTask restore(String actor, Instant at) {
    if (filing == Filing.INBOX) throw new IllegalStateException("待办已经在收件箱");
    return change(Change.RESTORED, actor, ownerId, organizationId, status, Filing.INBOX, at);
  }

  public boolean getCanReopen() {
    if (projectId != null || filing != Filing.INBOX || status == Status.IN_PROGRESS || REMINDER_CREATOR.equals(creatorId)) return false;
    return history.reversed().stream()
        .filter(event -> event.type() == Change.COMPLETED || event.type() == Change.EXPIRED)
        .findFirst().map(event -> ownerId.equals(event.actorId())).orElse(false);
  }

  public WorkTask reopen(String actor, Instant at) {
    if (!ownerId.equals(actor) || !getCanReopen()) throw new IllegalStateException("此项办理结果无法撤回");
    return change(Change.REOPENED, actor, ownerId, organizationId, Status.IN_PROGRESS, filing, at);
  }

  private void requireOpen() {
    if (status != Status.IN_PROGRESS) throw new IllegalStateException("只有待处理的任务可以办理或移交");
  }

  public void requireInbox() {
    if (filing != Filing.INBOX) throw new IllegalStateException("请先将待办恢复到收件箱");
  }

  private WorkTask change(Change type, String actor, String owner, String org, Status nextStatus,
                          Filing nextFiling, Instant at) {
    var events = new ArrayList<>(history);
    events.add(new Event(type, actor, ownerId, owner, organizationId, org, at));
    return new WorkTask(
        id,
        title,
        sopId,
        creatorId,
        owner,
        org,
        nextStatus,
        nextFiling,
        createdAt,
        at,
        nextStatus == Status.COMPLETED ? (completedAt == null ? at : completedAt) : null,
        dueAt,
        version + 1,
        events, projectId);
  }
}
