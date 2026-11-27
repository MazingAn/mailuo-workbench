package mailuo.workbench.platform.directory.adapter.out.mongo;

import static com.mongodb.client.model.Filters.*;
import static com.mongodb.client.model.Projections.include;
import static com.mongodb.client.model.Sorts.ascending;
import static com.mongodb.client.model.Updates.*;

import com.mongodb.ErrorCategory;
import com.mongodb.MongoWriteException;
import com.mongodb.WriteConcern;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import mailuo.workbench.platform.directory.domain.EmployeeField;
import mailuo.workbench.platform.directory.port.out.EmployeeFieldStore;
import org.bson.Document;

public final class MongoEmployeeFields implements EmployeeFieldStore {
  public List<String> usedValues(String key) {
    return people.distinct("customFields." + key, String.class).into(new ArrayList<>());
  }

  private final MongoCollection<Document> fields;
  private final MongoCollection<Document> people;

  public MongoEmployeeFields(MongoDatabase database) {
    var db =
        database
            .withReadPreference(com.mongodb.ReadPreference.primary())
            .withWriteConcern(WriteConcern.MAJORITY);
    fields = db.getCollection("directory_employee_fields");
    people = db.getCollection("directory_people");
  }

  public List<EmployeeField> definitions() {
    return fields
        .find()
        .sort(ascending("label", "_id"))
        .map(
            d ->
                new EmployeeField(
                    d.getString("_id"),
                    d.getString("label"),
                    EmployeeField.Kind.valueOf(d.getString("kind")),
                    d.getList("options", String.class),
                    d.getBoolean("enabled"),
                    d.getLong("version")))
        .into(new ArrayList<>());
  }

  public void saveDefinition(EmployeeField f) {
    var doc =
        new Document("_id", f.key())
            .append("label", f.label())
            .append("kind", f.kind().name())
            .append("enabled", f.enabled())
            .append("options", f.options())
            .append("version", f.version() + 1);
    if (f.version() == 0) {
      try {
        fields.insertOne(doc);
        return;
      } catch (MongoWriteException e) {
        if (e.getError().getCategory() != ErrorCategory.DUPLICATE_KEY) throw e;
      }
    } else if (fields
            .replaceOne(and(eq("_id", f.key()), eq("version", f.version())), doc)
            .getMatchedCount()
        == 1) return;
    throw new IllegalStateException("字段定义已存在或已变更，请重新读取");
  }

  public Values values(String personId) {
    var doc =
        people
            .find(eq("_id", personId))
            .projection(include("customFieldsVersion", "customFields"))
            .first();
    if (doc == null) throw new IllegalArgumentException("员工不存在");
    var values = new HashMap<String, String>();
    var entries = doc.get("customFields", Document.class);
    if (entries != null) for (var key : entries.keySet()) values.put(key, entries.getString(key));
    return new Values(doc.get("customFieldsVersion", 0L), values);
  }

  public void replaceValues(String personId, long version, Map<String, String> values) {
    var expected =
        version == 0
            ? or(eq("customFieldsVersion", 0L), exists("customFieldsVersion", false))
            : eq("customFieldsVersion", version);
    var result =
        people.updateOne(
            and(eq("_id", personId), expected),
            combine(set("customFields", new Document(values)), inc("customFieldsVersion", 1L)));
    if (result.getMatchedCount() == 0) throw new IllegalStateException("档案已改变，请重新读取");
  }
}
