package mailuo.workbench.ai.conversation;

import static org.junit.jupiter.api.Assertions.*;

import com.mongodb.client.MongoClients;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import mailuo.workbench.ai.conversation.adapter.out.mongo.MongoAgentConversations;
import mailuo.workbench.ai.conversation.application.AgentConversations;
import mailuo.workbench.ai.conversation.domain.AgentConversation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/** Each run writes only to its own temporary database. */
@EnabledIfEnvironmentVariable(named = "MAILUO_DIRECTORY_TEST_MONGO", matches = ".+")
class AgentConversationsMongoTests {
  private static final String ALICE = "qa-alice";
  private static final String BOB = "qa-bob";
  private static final Instant CREATED = Instant.parse("2026-11-19T02:00:00Z");
  private static final Instant CHANGED = CREATED.plusSeconds(2);

  @Test
  void persistsOnlyTheAwaitedCapabilityAndChecksItOnReplay() throws Exception {
    withDatabase((store, reopened) -> {
      var service = new AgentConversations(store, clock(CREATED));
      var reader = new AgentConversations(reopened, clock(CHANGED));
      var chat = service.create(ALICE, "补充查询对象").id();
      var ordinary = service.append(ALICE, chat, uuid(), null, "你好", "你好", null);
      String turnId = uuid(), prompt = "查一下项目", reply = "请补充项目全名。";
      var turn = service.appendClarification(ALICE, chat, turnId, prompt, reply, "resource.project");
      var stored = reader.get(ALICE, chat).turns();
      assertEquals(ordinary, stored.getFirst());
      assertNull(stored.getFirst().awaitingCapability());
      assertEquals("resource.project", stored.getLast().awaitingCapability());
      assertTrue(stored.getLast().references().isEmpty());
      assertNull(stored.getLast().actionDraft());
      assertEquals(turn, reader.appendClarification(ALICE, chat, turnId, prompt, reply, "resource.project"));
      assertThrows(IllegalStateException.class, () -> reader.appendClarification(ALICE, chat, turnId, prompt, reply, "resource.contract"));
      assertThrows(IllegalStateException.class, () -> reader.append(ALICE, chat, turnId, null, prompt, reply, null));
      for (String invalid : List.of("conversation.general", "请查询甲公司")) {
        assertThrows(IllegalArgumentException.class, () -> reader.appendClarification(ALICE, chat, uuid(), prompt, reply, invalid));
      }
      assertEquals(List.of(ordinary, turn), reader.get(ALICE, chat).turns());
    });
  }

  @Test
  void reloadsPendingFormWithoutPromotingItToAReceipt() throws Exception {
    withDatabase((store, reopened) -> {
      var service = new AgentConversations(store, clock(CREATED));
      String chat = service.create(ALICE, "办理").id();
      String turnId = uuid();
      var draft = new mailuo.workbench.ai.conversation.domain.ActionDraft("PROJECT_NOTE", java.util.Map.of(
          "projectId","p1", "projectName","巡检", "stepId","s1", "stageTitle","联调", "version","1", "note","等回签"));
      var refs = List.of(new mailuo.workbench.ai.conversation.api.ResourceContext.Ref("PROJECT","p1"));
      assertThrows(IllegalArgumentException.class, () -> service.append(ALICE,chat,turnId,null,"追加备注","待确认","qa",List.of(),draft));
      var pending = service.append(ALICE,chat,turnId,null,"追加备注","待确认","qa",refs,draft);
      var reader = new AgentConversations(reopened, clock(CHANGED));
      assertEquals(draft, reader.get(ALICE,chat).turns().getFirst().actionDraft());
      assertEquals(pending, reader.append(ALICE,chat,turnId,null,"追加备注","待确认","qa",refs,draft));
      assertThrows(IllegalStateException.class, () -> reader.append(ALICE,chat,turnId,null,"追加备注","待确认","qa",refs));
      assertThrows(AgentConversations.Missing.class, () -> reader.get(BOB,chat));
    });
  }

  @Test
  void persistsAcrossInstancesAndIsolatesEveryOperationByOwner() throws Exception {
    withDatabase(
        (store, reconnected) -> {
          var firstClient = new AgentConversations(store, clock(CREATED));
          var secondClient = new AgentConversations(reconnected, clock(CHANGED));
          var chat = firstClient.create(ALICE, null);
          assertEquals("新对话", chat.title());
          var otherChat = firstClient.create(ALICE, "先办其他事");
          var bobChat = firstClient.create(BOB, "另一位员工的个人对话");
          String id = chat.id();

          assertThrows(AgentConversations.Missing.class, () -> secondClient.get(BOB, id));
          assertThrows(AgentConversations.Missing.class, () -> secondClient.rename(BOB, id, "无权更名"));
          assertThrows(AgentConversations.Missing.class, () -> secondClient.delete(BOB, id));
          assertThrows(AgentConversations.Missing.class, () -> secondClient.append(
              BOB, id, uuid(), null, "无权发送", "无权保存", null));
          assertEquals(List.of(bobChat.id()), secondClient.list(BOB).stream().map(AgentConversation::id).toList());

          var turn = firstClient.append(ALICE, id, uuid(), "qa-sop", "输入", "回答\n保留换行", "qa-route");
          firstClient.append(ALICE, otherChat.id(), uuid(), null, "普通输入", "普通答复", "qa-route");
          assertEquals(List.of(otherChat.id()), secondClient.list(ALICE, true).stream().map(AgentConversation::id).toList());
          assertEquals(List.of(turn), secondClient.get(ALICE, id).turns());
          secondClient.rename(ALICE, id, "  继续核对  ");
          assertEquals("继续核对", firstClient.get(ALICE, id).title());
          assertEquals(CHANGED, firstClient.get(ALICE, id).updatedAt());
          assertEquals(List.of(id, otherChat.id()), firstClient.list(ALICE).stream().map(AgentConversation::id).toList());
          assertEquals(List.of(), firstClient.list(ALICE).getFirst().turns());
          assertThrows(IllegalStateException.class, () -> store.checkPersonDeletion(ALICE));

          secondClient.delete(ALICE, id);
          assertThrows(AgentConversations.Missing.class, () -> firstClient.get(ALICE, id));
          assertThrows(AgentConversations.Missing.class, () -> firstClient.append(
              ALICE, id, turn.id(), null, "已不存在", "已不存在", null));
          secondClient.delete(ALICE, otherChat.id());
          assertDoesNotThrow(() -> store.checkPersonDeletion(ALICE));
        });
  }

  @Test
  void sameTurnRetriesConcurrentlyAndDoesNotOverwriteOtherTurns() throws Exception {
    withDatabase(
        (store, reconnected) -> {
          var firstClient = new AgentConversations(store, clock(CREATED));
          var secondClient = new AgentConversations(reconnected, clock(CHANGED));
          var id = firstClient.create(ALICE, "并发回归").id();
          var sameTurn = uuid();
          var nextTurn = uuid();
          Callable<AgentConversation.Turn> first =
              () -> firstClient.append(ALICE, id, sameTurn, null, "同一输入", "同一回答", null);
          Callable<AgentConversation.Turn> replay =
              () -> secondClient.append(ALICE, id, sameTurn, null, "同一输入", "同一回答", null);
          Callable<AgentConversation.Turn> next =
              () -> secondClient.append(ALICE, id, nextTurn, null, "下一输入", "下一回答", null);
          try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var results = executor.invokeAll(List.of(first, replay, next));
            assertEquals(results.get(0).get(), results.get(1).get());
            assertEquals(nextTurn, results.get(2).get().id());
          }
          assertEquals(2, secondClient.get(ALICE, id).turns().size());
          assertEquals(CHANGED, firstClient.get(ALICE, id).updatedAt());
          assertThrows(IllegalStateException.class, () -> firstClient.append(
              ALICE, id, sameTurn, null, "另一输入", "同一回答", null));
          assertThrows(IllegalArgumentException.class, () -> firstClient.append(
              ALICE, id, uuid(), null, " ", "同一回答", null));
          assertEquals(2, secondClient.get(ALICE, id).turns().size());
        });
  }

  private static Clock clock(Instant time) {
    return Clock.fixed(time, ZoneOffset.UTC);
  }

  private static String uuid() {
    return UUID.randomUUID().toString();
  }

  private static void withDatabase(Scenario scenario) throws Exception {
    var uri = System.getenv("MAILUO_DIRECTORY_TEST_MONGO");
    try (var client = MongoClients.create(uri); var second = MongoClients.create(uri)) {
      var name = "mailuo_qa_agent_chat_" + uuid().replace("-", "");
      var database = client.getDatabase(name);
      try {
        var store = new MongoAgentConversations(database);
        store.initializeIndexes();
        scenario.run(store, new MongoAgentConversations(second.getDatabase(name)));
      } finally {
        database.drop();
      }
    }
  }

  private interface Scenario {
    void run(MongoAgentConversations store, MongoAgentConversations reconnected) throws Exception;
  }
}
