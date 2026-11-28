package mailuo.workbench.ai.conversation.application;

import java.time.Clock;
import java.time.Instant;
import java.util.*;
import mailuo.workbench.ai.conversation.api.ConversationOrganization.*;
import mailuo.workbench.ai.conversation.port.out.*;
import mailuo.workbench.ai.conversation.port.out.ConversationOrganizationStore.Stored;
import mailuo.workbench.platform.identity.api.Actor;

public final class OrganizeConversations {
  private final ConversationOrganizationStore store;
  private final ConversationSubjects subjects;
  private final Clock clock;
  public OrganizeConversations(ConversationOrganizationStore store, ConversationSubjects subjects, Clock clock) {
    this.store = store; this.subjects = subjects; this.clock = clock;
  }
  private record Key(Kind kind, String id) {}
  private record Resolved(Entry entry, long expectedVersion, boolean includesDraft) {}
  private static final Comparator<Instant> TIMESTAMPS = Comparator.nullsFirst(Comparator.naturalOrder());

  private Resolved resolve(Actor actor, Kind requested, String id) {
    Kind kind = subjects.availableKind(actor, requested, id);
    var current = store.find(actor.employeeId(), kind, id).orElse(null);
    Stored draft = kind == Kind.CONTRACT_FOLLOW_UP && (current == null || !current.includesDraft())
        ? store.find(actor.employeeId(), Kind.CONTRACT_DRAFT, id).orElse(null) : null;
    return combine(kind, id, current, draft);
  }

  private static Resolved combine(Kind kind, String id, Stored current, Stored legacyDraft) {
    var entry = current == null ? new Entry(kind, id, 0, null, null, State.ACTIVE, null) : current.entry();
    boolean includesDraft = current != null && current.includesDraft();
    if (legacyDraft == null || includesDraft) return new Resolved(entry, entry.version(), includesDraft);
    var draft = legacyDraft.entry();
    var latest = TIMESTAMPS.compare(entry.updatedAt(), draft.updatedAt()) >= 0 ? entry : draft;
    var earlier = latest == entry ? draft : entry;
    // Old clients wrote to both keys independently. Keep the most restrictive state until explicitly changed.
    var state = entry.state() == State.DELETED || draft.state() == State.DELETED ? State.DELETED
        : entry.state() == State.ARCHIVED || draft.state() == State.ARCHIVED ? State.ARCHIVED : State.ACTIVE;
    var merged = new Entry(kind, id, entry.version() + draft.version(),
        latest.category() == null ? earlier.category() : latest.category(),
        latest.projectId() == null ? earlier.projectId() : latest.projectId(),
        state, latest.updatedAt(), entry.conversationStarted() || draft.conversationStarted());
    return new Resolved(merged, entry.version(), true);
  }

  private boolean save(Actor actor, Entry entry, Resolved previous) {
    // One CAS on the permanent key commits the merge. The retained legacy row can never undo a later clear or restore.
    return store.save(actor.employeeId(), new Stored(entry, previous.includesDraft()), previous.expectedVersion());
  }
  public Entry read(Actor actor, Kind kind, String id) { return resolve(actor, kind, id).entry(); }
  public Entry change(Actor actor, Kind kind, String id, Change input) {
    var previous = resolve(actor, kind, id);
    var existing = previous.entry();
    if (input.version() != existing.version() || input.version() < 0)
      throw new IllegalStateException("对话整理信息已有更新");
    if (input.state() == null) throw new IllegalArgumentException("请选择对话状态");
    String category = input.category() == null || input.category().isBlank() ? null : input.category().strip();
    if (category != null && (category.length() > 80 || category.indexOf('\0') >= 0))
      throw new IllegalArgumentException("对话分类最多 80 个字符");
    if (input.projectId() != null && !java.util.Objects.equals(existing.projectId(), input.projectId()))
      subjects.requireProject(actor, input.projectId());
    var changed = new Entry(existing.kind(), id, input.version() + 1, category, input.projectId(), input.state(), clock.instant(), existing.conversationStarted());
    if (!save(actor, changed, previous)) throw new IllegalStateException("对话整理信息已有更新");
    return changed;
  }
  public Entry start(Actor actor, Kind kind, String id) {
    return start(actor, kind, id, null);
  }
  public Entry start(Actor actor, Kind kind, String id, java.time.Instant observedAt) {
    var previous = resolve(actor, kind, id);
    var existing = previous.entry();
    // A catalog timestamp proves there are actual local messages, even for old tombstones without the start marker.
    if (existing.state() == State.DELETED && observedAt == null) throw new IllegalStateException("对话已删除，请先从已删除列表恢复");
    if (existing.conversationStarted()) return existing;
    var now = clock.instant();
    var started = new Entry(existing.kind(), id, existing.version() + 1, existing.category(), existing.projectId(),
        existing.state(), observedAt != null && observedAt.isBefore(now) ? observedAt : now, true);
    if (save(actor, started, previous)) return started;
    var current = read(actor, kind, id);
    if (current.conversationStarted() && (current.state() != State.DELETED || observedAt != null)) return current;
    throw new IllegalStateException("对话信息已有更新，请重新打开");
  }
  public Entry activity(Actor actor, Kind kind, String id) {
    for (int attempt = 0; attempt < 3; attempt++) {
      var previous = resolve(actor, kind, id);
      var current = previous.entry();
      if (current.state() == State.DELETED) throw new IllegalStateException("对话已删除，请先恢复");
      var updated = new Entry(current.kind(), id, current.version() + 1, current.category(), current.projectId(),
          current.state(), clock.instant(), true);
      if (save(actor, updated, previous)) return updated;
    }
    throw new IllegalStateException("对话信息已有更新，请刷新最近对话");
  }
  public List<Entry> list(Actor actor, int offset, int limit) {
    if (offset < 0 || offset > 1000000 || limit < 1 || limit > 100) throw new IllegalArgumentException("对话整理分页无效");
    return projection(actor).stream().map(HistoryItem::organization).filter(e -> e.version() > 0)
        .sorted(Comparator.comparing(Entry::updatedAt, TIMESTAMPS.reversed()).thenComparing(Entry::kind).thenComparing(Entry::subjectId))
        .skip(offset).limit(limit).toList();
  }

  private List<HistoryItem> projection(Actor actor) {
    var metadata = new HashMap<Key, Stored>();
    var contractIds = new HashSet<String>();
    for (int start = 0;; start += 100) {
      var page = store.list(actor.employeeId(), start, 100);
      for (var row : page) {
        var e = row.entry();
        metadata.put(new Key(e.kind(), e.subjectId()), row);
        if (e.kind() != Kind.GENERAL) contractIds.add(e.subjectId());
      }
      if (page.size() < 100) break;
    }
    var result = new ArrayList<HistoryItem>();
    // owned() supplies ordinary conversations and still-open intake drafts. Registered contracts always reopen follow-up.
    for (var source : subjects.owned(actor)) {
      if (source.kind() == Kind.CONTRACT_DRAFT) contractIds.remove(source.id());
      var entry = combine(source.kind(), source.id(), metadata.get(new Key(source.kind(), source.id())), null).entry();
      result.add(historyItem(source, entry));
    }
    for (var id : contractIds) {
      try {
        var source = subjects.describeFollowUp(actor, id);
        var entry = combine(Kind.CONTRACT_FOLLOW_UP, id, metadata.get(new Key(Kind.CONTRACT_FOLLOW_UP, id)),
            metadata.get(new Key(Kind.CONTRACT_DRAFT, id))).entry();
        result.add(historyItem(source, entry));
      } catch (AgentConversations.Missing | mailuo.workbench.platform.identity.api.AccessDenied unavailable) {
        // Revoked sources stay outside the employee's history projection.
      }
    }
    return result;
  }

  private static HistoryItem historyItem(Subject source, Entry entry) {
    var updated = TIMESTAMPS.compare(entry.updatedAt(), source.updatedAt()) > 0 ? entry.updatedAt() : source.updatedAt();
    return new HistoryItem(new Subject(source.kind(), source.id(), source.title(), source.detail(), updated), entry);
  }

  public HistoryPage history(Actor actor, Kind kind, State state, String category, String projectId, String query, int offset, int limit) {
    if (offset < 0 || offset > 1000000 || limit < 1 || limit > 100) throw new IllegalArgumentException("历史分页无效");
    String term = query == null ? "" : query.strip().toLowerCase(Locale.ROOT);
    var all = projection(actor).stream()
        .filter(item -> item.subject().kind() == Kind.GENERAL || item.organization().conversationStarted()).toList();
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
