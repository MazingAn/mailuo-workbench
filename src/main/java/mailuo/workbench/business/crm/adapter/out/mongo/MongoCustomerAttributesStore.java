package mailuo.workbench.business.crm.adapter.out.mongo;

import static com.mongodb.client.model.Filters.and;
import static com.mongodb.client.model.Filters.eq;

import com.mongodb.ErrorCategory;
import com.mongodb.MongoWriteException;
import com.mongodb.ReadPreference;
import com.mongodb.WriteConcern;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import java.util.Date;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import mailuo.workbench.business.crm.api.CustomerAttributes.Profile;
import mailuo.workbench.business.crm.api.CustomerAttributes.Section;
import mailuo.workbench.business.crm.api.CustomerFeedback.Category;
import mailuo.workbench.business.crm.api.CustomerFeedback.Source;
import mailuo.workbench.business.crm.port.out.CustomerAttributesStore;
import org.bson.Document;

public final class MongoCustomerAttributesStore implements CustomerAttributesStore {
  private final MongoCollection<Document> profiles;

  public MongoCustomerAttributesStore(MongoDatabase database) {
    profiles = database.getCollection("crm_customer_attributes").withReadPreference(ReadPreference.primary())
        .withWriteConcern(WriteConcern.MAJORITY);
  }

  @Override
  public Optional<Profile> find(String personId) {
    return Optional.ofNullable(profiles.find(eq("_id", personId)).first()).map(MongoCustomerAttributesStore::profile);
  }

  @Override
  public boolean save(Profile profile, long previousVersion) {
    var sections = new Document();
    profile.sections().forEach((category, section) -> sections.put(category.name(),
        new Document("selections", new Document(section.selections())).append("source", section.source().name())
            .append("observedOn", section.observedOn()).append("observation", section.observation())
            .append("guidance", section.guidance())));
    var document = new Document("_id", profile.personId()).append("version", profile.version()).append("sections", sections)
        .append("updatedById", profile.updatedById()).append("updatedByName", profile.updatedByName())
        .append("updatedAt", Date.from(profile.updatedAt()));
    if (previousVersion != 0)
      return profiles.replaceOne(and(eq("_id", profile.personId()), eq("version", previousVersion)), document)
          .getMatchedCount() == 1;
    try {
      profiles.insertOne(document);
      return true;
    } catch (MongoWriteException failure) {
      if (failure.getError().getCategory() != ErrorCategory.DUPLICATE_KEY) throw failure;
      return false;
    }
  }

  private static Profile profile(Document row) {
    var sections = new EnumMap<Category, Section>(Category.class);
    row.get("sections", Document.class).forEach((category, value) -> {
      var section = (Document) value;
      var selections = new HashMap<String, List<String>>();
      var fields = section.get("selections", Document.class);
      for (var code : fields.keySet()) selections.put(code, fields.getList(code, String.class));
      sections.put(Category.valueOf(category), new Section(selections, Source.valueOf(section.getString("source")),
          section.getString("observedOn"), section.getString("observation"), section.getString("guidance")));
    });
    return new Profile(row.getString("_id"), row.getLong("version"), sections, row.getString("updatedById"),
        row.getString("updatedByName"), row.getDate("updatedAt").toInstant());
  }
}
