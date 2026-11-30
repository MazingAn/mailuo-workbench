package mailuo.workbench.business.workforce.adapter.out.mongo;

import static com.mongodb.client.model.Filters.and;
import static com.mongodb.client.model.Filters.eq;
import static com.mongodb.client.model.Indexes.ascending;
import static com.mongodb.client.model.Indexes.compoundIndex;
import static com.mongodb.client.model.Indexes.descending;
import static com.mongodb.client.model.Projections.include;

import com.mongodb.ErrorCategory;
import com.mongodb.MongoWriteException;
import com.mongodb.ReadPreference;
import com.mongodb.WriteConcern;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.IndexOptions;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import mailuo.workbench.business.workforce.api.MarketFollowUp.Input;
import mailuo.workbench.business.workforce.api.MarketFollowUp.Item;
import mailuo.workbench.business.workforce.port.out.FollowUpStore;
import mailuo.workbench.platform.directory.api.DirectoryReferenceGuard;
import org.bson.Document;

public final class MongoFollowUps implements FollowUpStore, DirectoryReferenceGuard {
  private final MongoCollection<Document> records;

  public MongoFollowUps(MongoDatabase database) {
    records = database.getCollection("market_follow_ups")
        .withReadPreference(ReadPreference.primary()).withWriteConcern(WriteConcern.MAJORITY);
    records.createIndex(ascending("recordedBy", "requestId"), new IndexOptions().unique(true));
    records.createIndex(compoundIndex(ascending("recordedBy", "customerId"), descending("recordedAt", "_id")));
    records.createIndex(compoundIndex(ascending("customerId"), descending("recordedAt", "_id")));
  }

  @Override public Item record(String employeeId, Input input, Instant at) {
    var row = new Document("_id", UUID.randomUUID().toString()).append("recordedBy", employeeId)
        .append("requestId", input.requestId()).append("customerId", input.customerId())
        .append("subject", input.subject()).append("outcome", input.outcome()).append("nextStep", input.nextStep())
        .append("taskId", input.taskId()).append("recordedAt", Date.from(at));
    try {
      records.insertOne(row);
      return item(row);
    } catch (MongoWriteException conflict) {
      if (conflict.getError().getCategory() != ErrorCategory.DUPLICATE_KEY) throw conflict;
      return readCommitted(employeeId, input);
    }
  }

  @Override public Item readCommitted(String employeeId, Input input) {
    var saved = records.find(and(eq("recordedBy", employeeId), eq("requestId", input.requestId()))).first();
    if (saved == null) throw new IllegalStateException("已登记的跟进回执不存在");
    var prior = new Input(saved.getString("customerId"), saved.getString("requestId"), saved.getString("subject"),
        saved.getString("outcome"), saved.getString("nextStep"), saved.getString("taskId"));
    if (!input.equals(prior)) throw new IllegalStateException("同一请求编号已用于其他跟进内容");
    return item(saved);
  }

  @Override public List<Item> history(String employeeId, String customerId, int offset, int limit) {
    return records.find(and(eq("recordedBy", employeeId), eq("customerId", customerId)))
        .sort(descending("recordedAt", "_id")).skip(offset).limit(limit).map(MongoFollowUps::item)
        .into(new ArrayList<>());
  }

  private static Item item(Document row) {
    return new Item(row.getString("_id"), row.getString("customerId"), row.getString("subject"),
        row.getString("outcome"), row.getString("nextStep"), row.getString("taskId"), row.getString("recordedBy"),
        row.getDate("recordedAt").toInstant());
  }

  @Override public java.util.Optional<Item> find(String customerId, String id) {
    return java.util.Optional.ofNullable(records.find(and(eq("_id", id), eq("customerId", customerId))).first())
        .map(MongoFollowUps::item);
  }

  @Override public List<Item> customerHistory(String customerId, int offset, int limit) {
    return records.find(eq("customerId", customerId))
        .projection(include("customerId", "subject", "outcome", "nextStep", "recordedBy", "recordedAt"))
        .sort(descending("recordedAt", "_id")).skip(offset).limit(limit).map(MongoFollowUps::item).into(new ArrayList<>());
  }

  @Override public boolean hasHistory(String customerId) {
    return records.find(eq("customerId", customerId)).projection(include("_id")).first() != null;
  }

  @Override public void checkPersonDeletion(String personId) {
    if (records.find(eq("recordedBy", personId)).projection(new Document("_id", 1)).first() != null)
      throw new IllegalStateException("该员工已有市场客户跟进记录");
  }

  @Override public void checkOrganizationDeletion(String organizationId) {}
}
