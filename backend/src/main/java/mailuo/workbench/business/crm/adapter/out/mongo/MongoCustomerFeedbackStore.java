package mailuo.workbench.business.crm.adapter.out.mongo;

import static com.mongodb.client.model.Filters.and;
import static com.mongodb.client.model.Filters.eq;
import static com.mongodb.client.model.Indexes.ascending;
import static com.mongodb.client.model.Indexes.compoundIndex;
import static com.mongodb.client.model.Indexes.descending;

import com.mongodb.ErrorCategory;
import com.mongodb.MongoWriteException;
import com.mongodb.ReadPreference;
import com.mongodb.WriteConcern;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import mailuo.workbench.business.crm.api.CustomerFeedback.Category;
import mailuo.workbench.business.crm.api.CustomerFeedback.Entry;
import mailuo.workbench.business.crm.api.CustomerFeedback.Source;
import mailuo.workbench.business.crm.port.out.CustomerFeedbackStore;
import org.bson.Document;
import org.bson.conversions.Bson;

public final class MongoCustomerFeedbackStore implements CustomerFeedbackStore {
  private static final Bson ORDER = descending("createdAt", "_id");
  private final MongoCollection<Document> records;

  public MongoCustomerFeedbackStore(MongoDatabase database) {
    records = database.getCollection("crm_customer_feedback").withReadPreference(ReadPreference.primary())
        .withWriteConcern(WriteConcern.MAJORITY);
    records.createIndex(compoundIndex(ascending("personId"), ORDER));
    records.createIndex(compoundIndex(ascending("personId", "category"), ORDER));
  }

  @Override
  public List<Entry> list(String personId, Category category, int offset, int limit) {
    var person = eq("personId", personId);
    var filter = category == null ? person : and(person, eq("category", category.name()));
    return records.find(filter).sort(ORDER).skip(offset).limit(limit)
        .map(MongoCustomerFeedbackStore::entry).into(new ArrayList<>());
  }

  @Override
  public Optional<Entry> find(String personId, String id) {
    return Optional.ofNullable(records.find(and(eq("_id", id), eq("personId", personId))).first())
        .map(MongoCustomerFeedbackStore::entry);
  }

  @Override
  public boolean save(String personId, Entry entry, long previousVersion) {
    var document = new Document("_id", entry.id()).append("personId", personId).append("version", entry.version())
        .append("category", entry.category().name()).append("source", entry.source().name())
        .append("observedOn", entry.observedOn()).append("observation", entry.observation())
        .append("guidance", entry.guidance()).append("selections", new Document(entry.selections()))
        .append("authorId", entry.authorId()).append("authorName", entry.authorName())
        .append("createdAt", Date.from(entry.createdAt())).append("updatedAt", Date.from(entry.updatedAt()));
    if (previousVersion == 0) {
      try {
        records.insertOne(document);
        return true;
      } catch (MongoWriteException failure) {
        if (failure.getError().getCategory() != ErrorCategory.DUPLICATE_KEY) throw failure;
        return false;
      }
    }
    var filter = and(eq("_id", entry.id()), eq("personId", personId), eq("authorId", entry.authorId()),
        eq("version", previousVersion));
    return records.replaceOne(filter, document).getMatchedCount() == 1;
  }

  private static Entry entry(Document row) {
    return new Entry(row.getString("_id"), row.getLong("version"), Category.valueOf(row.getString("category")),
        Source.valueOf(row.getString("source")), row.getString("observedOn"), row.getString("observation"),
        row.getString("guidance"), selections(row), row.getString("authorId"), row.getString("authorName"),
        row.getDate("createdAt").toInstant(), row.getDate("updatedAt").toInstant());
  }

  private static Map<String, List<String>> selections(Document row) {
    var document = row.get("selections", Document.class);
    if (document == null) return Map.of();
    var selections = new HashMap<String, List<String>>();
    for (var code : document.keySet()) selections.put(code, List.copyOf(document.getList(code, String.class)));
    return Map.copyOf(selections);
  }
}
