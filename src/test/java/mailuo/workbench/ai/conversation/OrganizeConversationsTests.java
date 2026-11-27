package mailuo.workbench.ai.conversation;

import static org.junit.jupiter.api.Assertions.*;
import java.time.*;
import java.util.*;
import mailuo.workbench.ai.conversation.api.ConversationOrganization.*;
import mailuo.workbench.ai.conversation.application.OrganizeConversations;
import mailuo.workbench.ai.conversation.port.out.*;
import mailuo.workbench.platform.identity.api.Actor;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class OrganizeConversationsTests {
  private final Actor owner = new Actor("alice");
  private final Instant now = Instant.parse("2026-11-25T00:00:00Z");
  private final Map<String, Entry> rows = new HashMap<>();
  private final ConversationOrganizationStore store = new ConversationOrganizationStore() {
    private String key(String owner, Kind kind, String id) { return owner + ":" + kind + ":" + id; }
    public Optional<Entry> find(String owner, Kind kind, String id) { return Optional.ofNullable(rows.get(key(owner, kind, id))); }
    public boolean save(String owner, Entry entry, long expected) {
      if (find(owner, entry.kind(), entry.subjectId()).map(Entry::version).orElse(0L) != expected) return false;
      rows.put(key(owner, entry.kind(), entry.subjectId()), entry); return true;
    }
    public List<Entry> list(String owner, int offset, int limit) {
      return rows.entrySet().stream().filter(e -> e.getKey().startsWith(owner + ":"))
          .map(Map.Entry::getValue).skip(offset).limit(limit).toList();
    }
  };
  private final ConversationSubjects sources = new ConversationSubjects() {
    public void requireAvailable(Actor actor, Kind kind, String id) {}
    public void requireProject(Actor actor, String id) {}
    public Subject describeFollowUp(Actor actor, String id) { return new Subject(Kind.CONTRACT_FOLLOW_UP, id, "服务合同", "合同对话 · HT-1", now); }
    public List<Subject> owned(Actor actor) { return List.of(
        new Subject(Kind.GENERAL, "general", "普通消息", "普通对话", now),
        new Subject(Kind.CONTRACT_DRAFT, "form", "未完成表单", "合同录入对话", now)); }
  };
  private final OrganizeConversations service = new OrganizeConversations(store, sources, Clock.fixed(now, ZoneOffset.UTC));
  private List<HistoryItem> history(State state) { return service.history(owner, null, state, null, null, null, 0, 50).items(); }

  @Test void classifyingAFormDoesNotMakeItAConversationAndStartingIsIdempotent() {
    service.change(owner, Kind.CONTRACT_DRAFT, "form", new Change(0, "服务", "project-1", State.ACTIVE));
    assertEquals(List.of("general"), history(State.ACTIVE).stream().map(i -> i.subject().id()).toList());
    var started = service.start(owner, Kind.CONTRACT_DRAFT, "form");
    assertTrue(started.conversationStarted());
    assertEquals("服务", started.category());
    assertEquals("project-1", started.projectId());
    assertEquals(started, service.start(owner, Kind.CONTRACT_DRAFT, "form"));
    assertEquals(2, history(State.ACTIVE).size());
    var deleted = service.change(owner, Kind.CONTRACT_DRAFT, "form", new Change(started.version(), "服务", "project-1", State.DELETED));
    assertTrue(deleted.conversationStarted());
    assertEquals(1, history(State.DELETED).size());
    assertThrows(IllegalStateException.class, () -> service.start(owner, Kind.CONTRACT_DRAFT, "form"));
  }
  @Test void followUpUsesReadableContractTitleAndKeepsPersonalHistorySeparate() {
    service.start(owner, Kind.CONTRACT_FOLLOW_UP, "contract");
    var followUp = history(State.ACTIVE).stream().filter(i -> i.subject().kind() == Kind.CONTRACT_FOLLOW_UP).findFirst().orElseThrow();
    assertEquals("服务合同", followUp.subject().title());
    assertEquals(1, service.history(new Actor("bob"), null, State.ACTIVE, null, null, null, 0, 50).total());
  }
  @Test void persistedMetadataBeforeTheStartMarkerRemainsReadable() {
    var legacy = JsonMapper.builder().build().readValue("""
        {"kind":"CONTRACT_DRAFT","subjectId":"form","version":3,"category":"服务",
         "projectId":"project-1","state":"ACTIVE","updatedAt":null}
        """, Entry.class);
    assertFalse(legacy.conversationStarted());
    assertEquals("project-1", legacy.projectId());
    assertEquals(3, legacy.version());
  }
  @Test void successfulMessagesAdvanceRecentsWithoutLosingClassificationOrRevivingDeletedChats() {
    service.change(owner, Kind.CONTRACT_DRAFT, "form", new Change(0, "服务", "project-1", State.ACTIVE));
    var later = new OrganizeConversations(store, sources, Clock.fixed(now.plusSeconds(60), ZoneOffset.UTC));
    var updated = later.activity(owner, Kind.CONTRACT_DRAFT, "form");
    assertEquals("project-1", updated.projectId());
    assertEquals("服务", updated.category());
    var first = later.history(owner, null, State.ACTIVE, null, null, null, 0, 50).items().getFirst();
    assertEquals("form", first.subject().id());
    assertEquals(now.plusSeconds(60), first.subject().updatedAt());
    later.change(owner, Kind.CONTRACT_DRAFT, "form", new Change(updated.version(), "服务", "project-1", State.DELETED));
    assertThrows(IllegalStateException.class, () -> later.activity(owner, Kind.CONTRACT_DRAFT, "form"));
  }
  @Test void recoveringLocalChatsKeepsTheirOriginalTimeAndDoesNotOverrideCurrentEntries() {
    var observed = now.minusSeconds(3600);
    var restored = service.start(owner, Kind.CONTRACT_DRAFT, "form", observed);
    assertEquals(observed, restored.updatedAt());
    assertEquals(restored, service.start(owner, Kind.CONTRACT_DRAFT, "form", now));
    assertEquals(now, service.start(owner, Kind.CONTRACT_FOLLOW_UP, "future", now.plusSeconds(3600)).updatedAt());
  }
}
