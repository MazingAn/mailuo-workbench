package mailuo.workbench.ai.conversation.api;

import java.time.Instant;
import java.util.List;

/** 员工自己的会话整理信息。删除状态可恢复，业务资料由所属领域管理。 */
public final class ConversationOrganization {
  private ConversationOrganization() {}
  public enum Kind { GENERAL, CONTRACT_DRAFT, CONTRACT_FOLLOW_UP }
  public enum State { ACTIVE, ARCHIVED, DELETED }
  public record Entry(Kind kind, String subjectId, long version, String category, String projectId, State state,
                      Instant updatedAt, Boolean conversationStarted) {
    public Entry { conversationStarted = Boolean.TRUE.equals(conversationStarted); }
    public Entry(Kind kind, String subjectId, long version, String category, String projectId, State state, Instant updatedAt) {
      this(kind, subjectId, version, category, projectId, state, updatedAt, false);
    }
  }
  public record Change(long version, String category, String projectId, State state) {}
  public record Subject(Kind kind, String id, String title, String detail, Instant updatedAt) {}
  public record HistoryItem(Subject subject, Entry organization) {}
  public record HistoryPage(List<HistoryItem> items, int total, int nextOffset, boolean hasMore, List<String> categories) {}
}
