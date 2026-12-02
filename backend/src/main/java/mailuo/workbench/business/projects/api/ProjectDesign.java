package mailuo.workbench.business.projects.api;

import java.time.Instant;
import java.util.List;
import mailuo.workbench.business.projects.api.ProjectFile.PersonOption;

/** 项目技术方案、原文工作包以及可回查的办理结果。 */
public final class ProjectDesign {
  private ProjectDesign() {}
  public record Document(long version, String title, String body, String authorId, Instant updatedAt) {}
  public record Edit(Long version, String title, String body) {}
  public record TopicTurn(java.util.UUID id, String section, String question, String answer, String insertText) {}
  public record RecentTopic(String projectId, String mode, String projectName) {}
  public record TopicEdit(java.util.UUID after, TopicTurn turn) {}
  public record Proposal(String sourceKey, String sourceTitle, String sourceText, String title,
      String guidance, String criterion, String existingTaskId, String parentTaskId) {}
  public record Suggestions(long documentVersion, String method, List<Proposal> items, List<String> issues) {}
  public record Confirm(Long documentVersion, String sourceKey, String title, String guidance,
      String criterion, String ownerId, String parentTaskId) {}
  public record Submission(Long version, String evidence) {}
  public record Review(Long version, Boolean passed, String result) {}
  public record Event(String action, String actorId, Instant at, String text) {}
  public record Task(String id, String projectId, long documentVersion, String documentTitle, String sourceKey,
      String sourceTitle, String sourceText, String title, String guidance, String criterion, String ownerId,
      String status, long version, List<Event> history, boolean canSubmit, boolean canReview,
      String parentTaskId, Long parentDocumentVersion) {}
  public record View(Document document, boolean canManage, List<PersonOption> participantChoices, List<Task> tasks) {}
}
