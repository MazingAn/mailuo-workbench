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
import java.util.List;
import mailuo.workbench.business.crm.api.CustomerCareer.Appointment;
import mailuo.workbench.business.crm.port.out.CustomerCareerStore;
import org.bson.Document;
import org.bson.conversions.Bson;

public final class MongoCustomerCareerStore implements CustomerCareerStore {
  private static final String APPOINTMENT = "APPOINTMENT";
  private static final Bson ORDER = compoundIndex(descending("current", "date"), ascending("_id"));
  private final MongoCollection<Document> records;

  public MongoCustomerCareerStore(MongoDatabase database) {
    records = database.getCollection("crm_customer_career").withReadPreference(ReadPreference.primary())
        .withWriteConcern(WriteConcern.MAJORITY);
    records.createIndex(compoundIndex(ascending("personId", "kind"), ORDER));
  }

  @Override
  public List<Appointment> appointments(String personId, int offset, int limit) {
    return records.find(and(eq("personId", personId), eq("kind", APPOINTMENT))).sort(ORDER)
        .skip(offset).limit(limit).map(MongoCustomerCareerStore::appointment).into(new ArrayList<>());
  }

  @Override
  public Appointment saveAppointment(String personId, Appointment item) {
    return appointment(save(personId, item.id(), item.version(),
        new Document("date", item.startedOn()).append("current", item.current())
            .append("unitName", item.unitName()).append("department", item.department()).append("title", item.title())
            .append("endedOn", item.endedOn()).append("managedScope", item.managedScope())
            .append("responsibilities", item.responsibilities()).append("businessScope", item.businessScope())));
  }

  private Document save(String personId, String id, long version, Document fields) {
    var scope = and(eq("_id", id), eq("personId", personId), eq("kind", APPOINTMENT));
    var replacement = fields.append("_id", id).append("personId", personId).append("kind", APPOINTMENT)
        .append("version", version + 1);
    if (version == 0) {
      try {
        records.insertOne(replacement);
        return replacement;
      } catch (MongoWriteException failure) {
        if (failure.getError().getCategory() != ErrorCategory.DUPLICATE_KEY) throw failure;
      }
    } else if (records.replaceOne(and(scope, eq("version", version)), replacement).getMatchedCount() == 1) {
      return replacement;
    }
    // A retried request can read back its committed version.
    var saved = records.find(scope).first();
    if (replacement.equals(saved)) return saved;
    throw new IllegalStateException("经历已更新，请重新读取后再编辑");
  }

  private static Appointment appointment(Document row) {
    return new Appointment(row.getString("_id"), row.getLong("version"), row.getString("unitName"),
        row.getString("department"), row.getString("title"), row.getBoolean("current"), row.getString("date"),
        row.getString("endedOn"), row.getString("managedScope"), row.getString("responsibilities"), row.getString("businessScope"));
  }

}
