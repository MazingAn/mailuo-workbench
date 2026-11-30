package mailuo.workbench.ai.conversation.adapter.out.mongo;

import static com.mongodb.client.model.Filters.and;
import static com.mongodb.client.model.Filters.eq;
import static com.mongodb.client.model.Filters.ne;
import static com.mongodb.client.model.Filters.not;
import static com.mongodb.client.model.Indexes.ascending;
import static com.mongodb.client.model.Indexes.compoundIndex;
import static com.mongodb.client.model.Indexes.descending;
import static com.mongodb.client.model.Projections.elemMatch;
import static com.mongodb.client.model.Projections.exclude;
import static com.mongodb.client.model.Updates.combine;
import static com.mongodb.client.model.Updates.max;
import static com.mongodb.client.model.Updates.push;
import static com.mongodb.client.model.Updates.set;

import com.mongodb.MongoException;
import com.mongodb.ReadPreference;
import com.mongodb.WriteConcern;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.FindOneAndUpdateOptions;
import com.mongodb.client.model.ReturnDocument;
import com.mongodb.client.model.Sorts;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import mailuo.workbench.ai.conversation.domain.AgentConversation;
import mailuo.workbench.ai.conversation.domain.AgentConversation.Turn;
import mailuo.workbench.ai.conversation.port.out.AgentConversationStore;
import mailuo.workbench.platform.directory.api.DirectoryReferenceGuard;
import org.bson.Document;
import org.bson.conversions.Bson;

public final class MongoAgentConversations implements AgentConversationStore, DirectoryReferenceGuard {
  private final MongoCollection<Document> conversations;

  public MongoAgentConversations(MongoDatabase database) {
    conversations = database.getCollection("agent_conversations")
        .withReadPreference(ReadPreference.primary())
        .withWriteConcern(WriteConcern.MAJORITY);
  }

  public void initializeIndexes() {
    conversations.createIndex(compoundIndex(ascending("ownerId"), descending("updatedAt"), ascending("_id")));
  }

  @Override
  public List<AgentConversation> list(String ownerId, boolean generalOnly) {
    Bson owned = eq("ownerId", ownerId);
    // Legacy task chats share this collection. Keep their SOP context in the task workflow.
    Bson scope = generalOnly ? and(owned, not(Filters.elemMatch("turns", ne("sopId", null)))) : owned;
    return conversations.find(scope)
        .projection(exclude("turns"))
        .sort(Sorts.orderBy(Sorts.descending("updatedAt"), Sorts.ascending("_id")))
        .map(MongoAgentConversations::conversation)
        .into(new ArrayList<>());
  }

  @Override
  public Optional<AgentConversation> find(String ownerId, String id) {
    return Optional.ofNullable(conversations.find(owned(ownerId, id)).first())
        .map(MongoAgentConversations::conversation);
  }

  @Override
  public void create(String ownerId, AgentConversation conversation) {
    conversations.insertOne(new Document("_id", conversation.id())
        .append("ownerId", ownerId)
        .append("title", conversation.title())
        .append("createdAt", Date.from(conversation.createdAt()))
        .append("updatedAt", Date.from(conversation.updatedAt()))
        .append("turns", List.of()));
  }

  @Override
  public Optional<AgentConversation> rename(String ownerId, String id, String title, Instant updatedAt) {
    try {
      return Optional.ofNullable(conversations.findOneAndUpdate(
              owned(ownerId, id), combine(set("title", title), max("updatedAt", Date.from(updatedAt))),
              new FindOneAndUpdateOptions().projection(exclude("turns")).returnDocument(ReturnDocument.AFTER)))
          .map(MongoAgentConversations::conversation);
    } catch (MongoException failure) {
      throw mapWriteFailure(failure);
    }
  }

  @Override
  public boolean delete(String ownerId, String id) {
    return conversations.deleteOne(owned(ownerId, id)).getDeletedCount() != 0;
  }

  @Override
  public Optional<Turn> append(String ownerId, String id, Turn turn, String precedingTurnId) {
    var target = owned(ownerId, id);
    Bson appendable = and(target, ne("turns.id", turn.id()));
    if ("".equals(precedingTurnId)) appendable = and(appendable, eq("turns", List.of()));
    else if (precedingTurnId != null)
      appendable = and(appendable, Filters.expr(new Document("$eq",
          List.of(new Document("$arrayElemAt", List.of("$turns.id", -1)), precedingTurnId))));
    try {
      if (conversations.updateOne(
              appendable,
              combine(push("turns", document(turn)), max("updatedAt", Date.from(turn.createdAt()))))
              .getMatchedCount() != 0)
        return Optional.of(turn);
    } catch (MongoException failure) {
      throw mapWriteFailure(failure);
    }
    var existing = conversations.find(and(target, eq("turns.id", turn.id())))
        .projection(elemMatch("turns", eq("id", turn.id())))
        .first();
    if (existing == null) {
      if (precedingTurnId != null) throw new IllegalStateException("对话已有新的回复，请按最新一轮重新确认。");
      return Optional.empty();
    }
    return Optional.of(readTurn(existing.getList("turns", Document.class).getFirst()));
  }

  @Override
  public void checkPersonDeletion(String personId) {
    if (conversations.find(eq("ownerId", personId)).projection(new Document("_id", 1)).first() != null)
      throw new IllegalStateException("该员工有个人对话，请保留人员档案并按需停用账号");
  }

  @Override
  public void checkOrganizationDeletion(String id) {}

  private static RuntimeException mapWriteFailure(MongoException failure) {
    // MongoDB enforces its BSON size limit at the atomic write.
    return switch (failure.getCode()) {
      case 10334, 17419 -> new ConversationFull(failure);
      default -> failure;
    };
  }

  private static Bson owned(String ownerId, String id) {
    return and(eq("_id", id), eq("ownerId", ownerId));
  }

  private static AgentConversation conversation(Document document) {
    return new AgentConversation(
        document.getString("_id"), document.getString("title"), document.getDate("createdAt").toInstant(),
        document.getDate("updatedAt").toInstant(),
        document.getList("turns", Document.class, List.of()).stream()
            .map(MongoAgentConversations::readTurn).toList());
  }

  private static Document document(Turn turn) {
    var stored = new Document("id", turn.id())
        .append("sopId", turn.sopId()).append("prompt", turn.prompt())
        .append("actionDraft", turn.actionDraft() == null ? null : new Document("kind",turn.actionDraft().kind())
            .append("fields", new Document(new java.util.HashMap<>(turn.actionDraft().fields()))))
        .append("response", turn.response()).append("modelId", turn.modelId())
        .append("createdAt", Date.from(turn.createdAt()))
        .append("references",turn.references().stream().map(ref->new Document("kind",ref.kind()).append("id",ref.id())).toList());
    if (!turn.parts().isEmpty()) stored.append("parts",turn.parts().stream().map(MongoAgentConversations::document).toList());
    if (turn.awaitingCapability() != null) stored.append("awaitingCapability", turn.awaitingCapability());
    if (turn.inputClosed()) stored.append("inputClosed", true);
    return stored;
  }

  private static Turn readTurn(Document turn) {
    var draft = turn.get("actionDraft", Document.class);
    var action = draft == null ? null : new mailuo.workbench.ai.conversation.domain.ActionDraft(draft.getString("kind"),
        draft.get("fields",Document.class).entrySet().stream().collect(java.util.stream.Collectors.toMap(java.util.Map.Entry::getKey, e -> (String)e.getValue())));
    return new Turn(
        turn.getString("id"), turn.getString("sopId"), turn.getString("prompt"),
        turn.getString("response"), turn.getString("modelId"), turn.getDate("createdAt").toInstant(),
        turn.getList("references",Document.class,List.of()).stream().map(ref->new mailuo.workbench.ai.conversation.api.ResourceContext.Ref(ref.getString("kind"),ref.getString("id"))).toList(), action, turn.getString("awaitingCapability"),
        turn.getList("parts",Document.class,List.of()).stream().map(MongoAgentConversations::readTurn).toList(),
        Boolean.TRUE.equals(turn.getBoolean("inputClosed")));
  }
}
