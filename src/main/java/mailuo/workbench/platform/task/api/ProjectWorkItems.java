package mailuo.workbench.platform.task.api;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** 项目用例校验项目访问与核查资格，再调用此接口。项目任务与员工待办共用编号及版本。 */
public interface ProjectWorkItems {
  enum State { IN_PROGRESS, IN_REVIEW, RETURNED, PASSED }

  record Source(long documentVersion, String documentTitle, String sourceKey, String sourceTitle,
                String sourceText, String parentTaskId, Long parentDocumentVersion) {
    public Source(long version, String title, String key, String heading, String text) {
      this(version, title, key, heading, text, null, null);
    }
  }

  record Entry(State state, String actorId, String note, Instant at) {}

  record Item(String id, String projectId, String title, String guidance, String acceptanceCriteria,
              String ownerId, String organizationId, Source source, State state, long version,
              List<Entry> history, Instant createdAt, Instant updatedAt) {
    public Item { history = List.copyOf(history); }
  }

  Item create(String projectId, String requestId, String title, String guidance, String acceptanceCriteria,
              String actorId, String ownerId, String organizationId, Source source);

  List<Item> list(String projectId);

  Optional<Item> find(String id);

  Item submit(String id, long expectedVersion, String actorId, String evidence);

  Item review(String id, long expectedVersion, String actorId, boolean passed, String note);
}
