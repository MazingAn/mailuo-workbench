package mailuo.workbench.ai.conversation;

import static org.junit.jupiter.api.Assertions.*;
import java.time.*;
import java.util.*;
import mailuo.workbench.ai.conversation.api.ConversationOrganization.*;
import mailuo.workbench.ai.conversation.application.OrganizeConversations;
import mailuo.workbench.ai.conversation.port.out.*;
import mailuo.workbench.ai.conversation.port.out.ConversationOrganizationStore.Stored;
import mailuo.workbench.platform.identity.api.Actor;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class OrganizeConversationsTests {
  private final Actor owner = new Actor("alice");
  private final Instant now = Instant.parse("2026-11-25T00:00:00Z");
  private final Map<String, Stored> rows = new HashMap<>();
  private final Set<String> registered = new HashSet<>();
  private final Set<String> revoked = new HashSet<>();
  private final ConversationOrganizationStore store = new ConversationOrganizationStore() {
    private String key(String owner, Kind kind, String id) { return owner + ":" + kind + ":" + id; }
    public Optional<Stored> find(String owner, Kind kind, String id) { return Optional.ofNullable(rows.get(key(owner, kind, id))); }
    public boolean save(String owner, Stored value, long expected) {
      var entry = value.entry();
      if (find(owner, entry.kind(), entry.subjectId()).map(s -> s.entry().version()).orElse(0L) != expected) return false;
      rows.put(key(owner, entry.kind(), entry.subjectId()), value); return true;
    }
    public List<Stored> list(String owner, int offset, int limit) {
      return rows.entrySet().stream().filter(e -> e.getKey().startsWith(owner + ":"))
          .map(Map.Entry::getValue).skip(offset).limit(limit).toList();
    }
  };
  private final ConversationSubjects sources = new ConversationSubjects() {
    public Kind availableKind(Actor actor, Kind kind, String id) {
      if (kind == Kind.CONTRACT_FOLLOW_UP || registered.contains(id)) return describeFollowUp(actor, id).kind();
      return kind;
    }
    public void requireProject(Actor actor, String id) {}
    public Subject describeFollowUp(Actor actor, String id) {
      if (revoked.contains(id)) throw new mailuo.workbench.platform.identity.api.AccessDenied();
      return new Subject(Kind.CONTRACT_FOLLOW_UP, id, "服务合同", "合同对话 · HT-1", null);
    }
    public List<Subject> owned(Actor actor) {
      var result = new ArrayList<Subject>();
      result.add(new Subject(Kind.GENERAL, "general", "普通消息", "普通对话", now));
      if (actor.equals(owner) && !registered.contains("form"))
        result.add(new Subject(Kind.CONTRACT_DRAFT, "form", "未完成表单", "合同录入对话", now));
      return result;
    }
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

  @Test void registrationPromotesTheOwnedDraftAndKeepsItsMessagesIndexedAfterDraftCleanup() {
    service.change(owner, Kind.CONTRACT_DRAFT, "form", new Change(0, "商务", "p1", State.ARCHIVED));
    service.start(owner, Kind.CONTRACT_DRAFT, "form");
    registered.add("form");
    var alias = service.read(owner, Kind.CONTRACT_DRAFT, "form");
    assertEquals(Kind.CONTRACT_FOLLOW_UP, alias.kind());
    assertEquals(alias, service.read(owner, Kind.CONTRACT_FOLLOW_UP, "form"));
    assertEquals(List.of(alias), service.list(owner, 0, 1));
    assertEquals(0, history(State.ACTIVE).stream().filter(i -> i.subject().id().equals("form")).count());
    assertEquals(alias, history(State.ARCHIVED).getFirst().organization());
    var restored = service.change(owner, Kind.CONTRACT_DRAFT, "form", new Change(alias.version(), "商务", "p1", State.ACTIVE));
    rows.remove("alice:CONTRACT_DRAFT:form");
    assertEquals(restored, service.start(owner, Kind.CONTRACT_FOLLOW_UP, "form"));
    assertEquals("p1", restored.projectId());
  }

  @Test void historicalTwinKeysRemainOneAcrossDeleteRecoveryClearPaginationAndRevocation() {
    registered.add("form");
    var legacy = new Entry(Kind.CONTRACT_DRAFT, "form", 3, "旧分类", "p1", State.ARCHIVED, now.minusSeconds(30), true);
    var followUp = new Entry(Kind.CONTRACT_FOLLOW_UP, "form", 2, null, null, State.DELETED, now, true);
    store.save("alice", new Stored(legacy, false), 0);
    store.save("alice", new Stored(followUp, false), 0);
    var bob = new Actor("bob");
    service.start(bob, Kind.CONTRACT_FOLLOW_UP, "form");
    var entry = service.read(owner, Kind.CONTRACT_DRAFT, "form");
    assertEquals(5, entry.version());
    assertEquals("旧分类", entry.category());
    assertEquals("p1", entry.projectId());
    assertEquals(State.DELETED, entry.state());
    assertEquals(1, history(State.DELETED).size());
    assertEquals(0, service.list(owner, 1, 1).size());
    assertThrows(IllegalStateException.class, () -> service.start(owner, Kind.CONTRACT_DRAFT, "form"));
    assertEquals(entry, service.start(owner, Kind.CONTRACT_DRAFT, "form", now));
    assertThrows(IllegalStateException.class, () -> service.change(owner, followUp.kind(), "form", new Change(2, null, null, State.ACTIVE)));
    var restored = service.change(owner, Kind.CONTRACT_FOLLOW_UP, "form", new Change(entry.version(), null, null, State.ACTIVE));
    assertEquals(restored, service.start(owner, Kind.CONTRACT_DRAFT, "form", now.minusSeconds(60)));
    assertNull(restored.category());
    assertNull(restored.projectId());
    assertEquals(legacy, store.find("alice", Kind.CONTRACT_DRAFT, "form").orElseThrow().entry());
    assertEquals(List.of(restored), service.list(owner, 0, 100));
    assertTrue(history(State.DELETED).isEmpty());
    assertEquals(1, service.read(bob, Kind.CONTRACT_FOLLOW_UP, "form").version());
    revoked.add("form");
    assertTrue(service.list(owner, 0, 100).isEmpty());
    assertThrows(mailuo.workbench.platform.identity.api.AccessDenied.class, () -> service.read(owner, Kind.CONTRACT_DRAFT, "form"));
  }

  @Test void aCatalogMatchMakesAnOldTombstoneRecoverableOnlyInTheDeletedList() {
    registered.add("form");
    var legacy = new Entry(Kind.CONTRACT_DRAFT, "form", 2, "服务", "p1", State.DELETED, now);
    store.save("alice", new Stored(legacy, false), 0);
    var found = service.start(owner, Kind.CONTRACT_DRAFT, "form", now.minusSeconds(10));
    assertEquals(State.DELETED, found.state());
    assertTrue(found.conversationStarted());
    assertEquals(found, history(State.DELETED).getFirst().organization());
    assertEquals(found, service.start(owner, Kind.CONTRACT_FOLLOW_UP, "form", now));
    assertEquals(0, history(State.ACTIVE).stream().filter(i -> i.subject().id().equals("form")).count());
  }
}
