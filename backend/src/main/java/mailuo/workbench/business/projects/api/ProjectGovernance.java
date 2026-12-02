package mailuo.workbench.business.projects.api;

import java.time.Instant;
import java.util.List;

public final class ProjectGovernance {
  private ProjectGovernance() {}

  public enum Kind { RISK, ISSUE, CHANGE, DELIVERABLE, REVIEW, COMMUNICATION, TASK }
  public enum Status {
    OPEN, IN_PROGRESS, RESOLVED, CLOSED, PROPOSED, IN_REVIEW, APPROVED, REJECTED, IMPLEMENTED,
    DRAFT, SUBMITTED, ACCEPTED, RETURNED, PENDING, PASSED, PLANNED, RECORDED, TODO, BLOCKED, DONE
  }
  public record Member(String id, String name, List<String> roles) {}
  public record AssignedTask(String itemId, String projectId, String projectName, String title, String ownerId,
                             Status status, String dueOn, long version, String createdBy, Instant createdAt,
                             Instant updatedAt, boolean projectArchived) {}
  public record Edit(Long version, String requestId, Kind kind, String title, String description, Status status,
                     String ownerId, String dueOn, String stageId, List<String> materialIds,
                     boolean materialRequired, String note) {}
  public record Event(long version, Status status, String actorId, Instant at, String note,
                      String title, String stageId, List<String> materialIds) {}
  public record Item(String id, String projectId, Kind kind, String title, String description, Status status,
                     String ownerId, String dueOn, String stageId, List<String> materialIds, boolean materialRequired,
                     long version, List<Event> history, boolean canHandle) {}
  public record View(List<Item> items, List<Member> members, boolean canManage) {}
}
