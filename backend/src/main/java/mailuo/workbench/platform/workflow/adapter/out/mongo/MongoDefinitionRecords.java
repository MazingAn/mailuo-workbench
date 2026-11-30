package mailuo.workbench.platform.workflow.adapter.out.mongo;

import com.mongodb.ErrorCategory;
import com.mongodb.MongoWriteException;
import com.mongodb.ReadPreference;
import com.mongodb.WriteConcern;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Sorts;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import mailuo.workbench.platform.workflow.api.SopDefinition;
import org.bson.Document;

final class MongoDefinitionRecords<T> {
  private final MongoCollection<Document> records;
  private final String idField;
  private final Function<Document, T> decode;

  MongoDefinitionRecords(MongoDatabase database, String collection, String idField, Function<Document, T> decode) {
    this.records = database.getCollection(collection).withReadPreference(ReadPreference.primary())
        .withWriteConcern(WriteConcern.MAJORITY);
    this.idField = idField;
    this.decode = decode;
  }

  List<T> all() {
    return records.find().sort(Sorts.ascending(idField, "version")).map(decode::apply).into(new ArrayList<>());
  }

  Optional<T> find(String id, int version) {
    return Optional.ofNullable(records.find(Filters.eq("_id", key(id, version))).first()).map(decode);
  }

  void register(String id, int version, T expected, Document body) {
    body.append("_id", key(id, version)).append(idField, id).append("version", version);
    try {
      records.insertOne(body);
    } catch (MongoWriteException failure) {
      if (failure.getError().getCategory() != ErrorCategory.DUPLICATE_KEY) throw failure;
      if (find(id, version).filter(expected::equals).isEmpty())
        throw new IllegalStateException("该版本已发布，修改请使用新版本号");
    }
  }

  private static Document key(String id, int version) {
    return new Document("id", id).append("version", version);
  }

  static Document body(String name, List<SopDefinition.Step> steps) {
    return new Document("name", name).append("steps", steps.stream().map(step -> {
      var row = new Document("unitId", step.unitId()).append("version", step.version());
      if (step.kind() != SopDefinition.Kind.UNIT) row.append("kind", step.kind().name());
      return row;
    }).toList());
  }

  static List<SopDefinition.Step> readSteps(Document body) {
    return body.getList("steps", Document.class).stream().map(step -> new SopDefinition.Step(
        step.getString("unitId"), step.getInteger("version"), step.containsKey("kind")
            ? SopDefinition.Kind.valueOf(step.getString("kind")) : SopDefinition.Kind.UNIT)).toList();
  }
}
