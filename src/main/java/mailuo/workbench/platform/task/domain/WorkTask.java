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
    Instant createdAt,
    Instant updatedAt,
    Instant completedAt,
    long version,
    List<Event> history) {
  public enum Status {
    IN_PROGRESS,
    COMPLETED
  }

  public enum Change {
    CREATED,
    TRANSFERRED,
    MOVED,
    COMPLETED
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
    var event = new Event(Change.CREATED, creator, null, owner, null, organization, at);
    return new WorkTask(
        id,
        title,
        sopId,
        creator,
        owner,
        organization,
        Status.IN_PROGRESS,
        at,
        at,
        null,
        1,
        List.of(event));
  }

  public boolean sameCreation(WorkTask requested) {
    var initial = history.getFirst();
    return creatorId.equals(requested.creatorId)
        && title.equals(requested.title)
        && Objects.equals(sopId, requested.sopId)
        && initial.toOwnerId.equals(requested.ownerId)
        && initial.toOrganizationId.equals(requested.organizationId);
  }

  /** 原始创建回执供后续 SOP 步骤使用，即使任务已转交或完结。 */
  public WorkTask creationReceipt() {
    if (version == 1) return this;
    var first = history.getFirst();
    return create(id, title, sopId, creatorId, first.toOwnerId(), first.toOrganizationId(), createdAt);
  }

  public WorkTask transfer(String actor, String nextOwner, Instant at) {
    if (ownerId.equals(nextOwner)) throw new IllegalArgumentException("请选择另一位接手员工");
    return change(Change.TRANSFERRED, actor, nextOwner, organizationId, at);
  }

  public WorkTask move(String actor, String nextOrganization, Instant at) {
    if (organizationId.equals(nextOrganization)) throw new IllegalArgumentException("请选择另一个主责部门");
    return change(Change.MOVED, actor, ownerId, nextOrganization, at);
  }

  public WorkTask complete(String actor, Instant at) {
    return change(Change.COMPLETED, actor, ownerId, organizationId, at);
  }

  private WorkTask change(Change type, String actor, String owner, String org, Instant at) {
    if (status != Status.IN_PROGRESS) throw new IllegalStateException("该任务已完成");
    var events = new ArrayList<>(history);
    events.add(new Event(type, actor, ownerId, owner, organizationId, org, at));
    boolean done = type == Change.COMPLETED;
    return new WorkTask(
        id,
        title,
        sopId,
        creatorId,
        owner,
        org,
        done ? Status.COMPLETED : status,
        createdAt,
        at,
        done ? at : null,
        version + 1,
        events);
  }
}
