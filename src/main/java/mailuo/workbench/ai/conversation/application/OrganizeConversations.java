package mailuo.workbench.ai.conversation.application;

import java.time.Clock;
import java.util.List;
import java.util.*;
import mailuo.workbench.ai.conversation.api.ConversationOrganization.*;
import mailuo.workbench.ai.conversation.port.out.*;
import mailuo.workbench.platform.identity.api.Actor;

public final class OrganizeConversations {
  private final ConversationOrganizationStore store;
  private final ConversationSubjects subjects;
  private final Clock clock;
  public OrganizeConversations(ConversationOrganizationStore store, ConversationSubjects subjects, Clock clock) {
    this.store = store; this.subjects = subjects; this.clock = clock;
  }
  public Entry read(Actor actor, Kind kind, String id) {
    subjects.requireAvailable(actor, kind, id);
    return store.find(actor.employeeId(), kind, id)
        .orElse(new Entry(kind, id, 0, null, null, State.ACTIVE, null));
  }
  public Entry change(Actor actor, Kind kind, String id, Change input) {
    var existing = read(actor, kind, id);
    if (input.version() != existing.version() || input.version() < 0)
      throw new IllegalStateException("对话整理信息已有更新");
    if (input.state() == null) throw new IllegalArgumentException("请选择对话状态");
    String category = input.category() == null || input.category().isBlank() ? null : input.category().strip();
    if (category != null && (category.length() > 80 || category.indexOf('\0') >= 0))
      throw new IllegalArgumentException("对话分类最多 80 个字符");
    if (input.projectId() != null && !java.util.Objects.equals(existing.projectId(), input.projectId()))
      subjects.requireProject(actor, input.projectId());
    var changed = new Entry(kind, id, input.version() + 1, category, input.projectId(), input.state(), clock.instant(), existing.conversationStarted());
    if (!store.save(actor.employeeId(), changed, input.version())) throw new IllegalStateException("对话整理信息已有更新");
    return changed;
  }
  public Entry start(Actor actor, Kind kind, String id) {
    return start(actor, kind, id, null);
  }
  public Entry start(Actor actor, Kind kind, String id, java.time.Instant observedAt) {
    var existing = read(actor, kind, id);
    if (existing.state() == State.DELETED) throw new IllegalStateException("对话已删除，请先从已删除列表恢复");
    if (existing.conversationStarted()) return existing;
    var now = clock.instant();
    var started = new Entry(kind, id, existing.version() + 1, existing.category(), existing.projectId(),
        existing.state(), observedAt != null && observedAt.isBefore(now) ? observedAt : now, true);
    if (store.save(actor.employeeId(), started, existing.version())) return started;
    var current = read(actor, kind, id);
    if (current.conversationStarted() && current.state() != State.DELETED) return current;
    throw new IllegalStateException("对话信息已有更新，请重新打开");
  }
  public Entry activity(Actor actor, Kind kind, String id) {
    for (int attempt = 0; attempt < 3; attempt++) {
      var current = read(actor, kind, id);
      if (current.state() == State.DELETED) throw new IllegalStateException("对话已删除，请先恢复");
      var updated = new Entry(kind, id, current.version() + 1, current.category(), current.projectId(),
          current.state(), clock.instant(), true);
      if (store.save(actor.employeeId(), updated, current.version())) return updated;
    }
    throw new IllegalStateException("对话信息已有更新，请刷新最近对话");
  }
  public List<Entry> list(Actor actor, int offset, int limit) {
    if (offset < 0 || offset > 1000000 || limit < 1 || limit > 100) throw new IllegalArgumentException("对话整理分页无效");
    return store.list(actor.employeeId(), offset, limit);
  }

  public HistoryPage history(Actor actor, Kind kind, State state, String category, String projectId, String query, int offset, int limit) {
    if (offset < 0 || offset > 1000000 || limit < 1 || limit > 100) throw new IllegalArgumentException("历史分页无效");
    var metadata = new HashMap<String, Entry>();
    for (int start = 0;; start += 100) {
      var page = store.list(actor.employeeId(), start, 100);
      page.forEach(e -> metadata.put(e.kind() + ":" + e.subjectId(), e));
      if (page.size() < 100) break;
    }
    var subjectsList = new ArrayList<>(subjects.owned(actor));
    for (var entry : metadata.values()) {
      if (entry.kind() != Kind.CONTRACT_FOLLOW_UP || !entry.conversationStarted()) continue;
      try {
        var source = subjects.describeFollowUp(actor, entry.subjectId());
        subjectsList.add(new Subject(source.kind(), source.id(), source.title(), source.detail(), entry.updatedAt()));
      } catch (AgentConversations.Missing | mailuo.workbench.platform.identity.api.AccessDenied unavailable) {
        // Revoked sources stay outside the employee's history projection.
      }
    }
    String term = query == null ? "" : query.strip().toLowerCase(Locale.ROOT);
    var all = subjectsList.stream()
        .filter(s -> s.kind() != Kind.CONTRACT_DRAFT || metadata.containsKey(s.kind() + ":" + s.id())
            && metadata.get(s.kind() + ":" + s.id()).conversationStarted())
        .map(s -> {
          var entry = metadata.getOrDefault(s.kind() + ":" + s.id(), new Entry(s.kind(), s.id(), 0, null, null, State.ACTIVE, null));
          var updatedAt = s.updatedAt();
          if (entry.updatedAt() != null && (updatedAt == null || entry.updatedAt().isAfter(updatedAt))) updatedAt = entry.updatedAt();
          return new HistoryItem(new Subject(s.kind(), s.id(), s.title(), s.detail(), updatedAt), entry);
        }).toList();
    var categories = all.stream().map(h -> h.organization().category()).filter(Objects::nonNull).distinct().sorted().toList();
    var filtered = all.stream().filter(h -> kind == null || h.subject().kind() == kind)
        .filter(h -> h.organization().state() == state)
        .filter(h -> category == null || category.equals(h.organization().category()))
        .filter(h -> projectId == null || projectId.equals(h.organization().projectId()))
        .filter(h -> (h.subject().title() + " " + h.subject().detail()).toLowerCase(Locale.ROOT).contains(term))
        .sorted(Comparator.comparing((HistoryItem h) -> h.subject().updatedAt(),
            Comparator.nullsLast(Comparator.reverseOrder())).thenComparing(h -> h.subject().kind() + h.subject().id())).toList();
    int end = Math.min(filtered.size(), offset + limit);
    return new HistoryPage(filtered.subList(Math.min(offset, end), end), filtered.size(), end, end < filtered.size(), categories);
  }
}
