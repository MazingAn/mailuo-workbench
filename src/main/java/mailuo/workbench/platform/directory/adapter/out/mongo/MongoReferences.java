package mailuo.workbench.platform.directory.adapter.out.mongo;

import mailuo.workbench.platform.directory.api.Classification;
import static com.mongodb.client.model.Filters.*;

import com.mongodb.client.*;
import com.mongodb.client.model.UpdateOptions;
import java.util.*;
import mailuo.workbench.platform.directory.domain.*;
import mailuo.workbench.platform.directory.port.out.*;
import org.bson.Document;
import org.bson.conversions.Bson;

public final class MongoReferences implements ReferenceStore {
  private final MongoCollection<Document> categories;

  public MongoReferences(MongoDatabase database) {
    var db =
        database
            .withReadPreference(com.mongodb.ReadPreference.primary())
            .withWriteConcern(com.mongodb.WriteConcern.MAJORITY);
    categories = db.getCollection("directory_classifications");
  }

  public boolean isCategoryEnabled(String id) {
    return categories.find(and(eq("_id", id), eq("enabled", true))).first() != null;
  }

  @Override public boolean isEnabledClassification(String id, Classification.Kind kind) {
    return categories.find(and(eq("_id", id), eq("enabled", true), hasKind(kind))).first() != null;
  }

  public List<Classification> classifications() {
    return categories
        .find()
        .sort(new Document("name", 1))
        .map(
            d ->
                new Classification(
                    d.getString("_id"),
                    d.getString("name"),
                    d.getBoolean("enabled"),
                    d.getLong("version"),
                    d.getString("kind") == null ? null : Classification.Kind.valueOf(d.getString("kind"))))
        .into(new ArrayList<>());
  }

  public void saveClassification(Classification c) {
    var doc = fields(c).append("_id", c.id()).append("version", c.version() + 1);
    if (c.version() == 0) {
      try {
        categories.insertOne(doc);
        return;
      } catch (com.mongodb.MongoWriteException e) {
        if (e.getError().getCategory() != com.mongodb.ErrorCategory.DUPLICATE_KEY) throw e;
        throw new IllegalStateException("编号已存在，请重新读取", e);
      }
    }
    if (categories.replaceOne(and(eq("_id", c.id()), eq("version", c.version()), hasKind(c.kind())), doc)
        .getMatchedCount() != 1) throw new IllegalStateException("分类已变化或类型不符，请重新读取");
  }

  @Override public void seedClassifications(List<Classification> defaults) {
    for (var item : defaults) {
      categories.updateOne(eq("_id", item.id()), new Document("$setOnInsert", fields(item).append("version", 1L)),
          new UpdateOptions().upsert(true));
    }
  }

  private static Document fields(Classification item) {
    return new Document("name", item.name()).append("enabled", item.enabled()).append("kind", item.kind().name());
  }

  private static Bson hasKind(Classification.Kind kind) {
    return kind == Classification.Kind.GENERAL ? or(eq("kind", kind.name()), eq("kind", null)) : eq("kind", kind.name());
  }
}
