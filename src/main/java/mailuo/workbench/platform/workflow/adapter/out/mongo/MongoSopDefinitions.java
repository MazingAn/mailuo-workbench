package mailuo.workbench.platform.workflow.adapter.out.mongo;

import com.mongodb.client.MongoDatabase;
import java.util.List;
import java.util.Optional;
import mailuo.workbench.platform.workflow.api.SopDefinition;
import mailuo.workbench.platform.workflow.api.SopDefinitions;

public final class MongoSopDefinitions implements SopDefinitions {
  private final MongoDefinitionRecords<SopDefinition> records;

  public MongoSopDefinitions(MongoDatabase database) {
    records = new MongoDefinitionRecords<>(database, "sop_definitions", "sopId", doc -> new SopDefinition(
        doc.getString("sopId"), doc.getInteger("version"), doc.getString("name"), MongoDefinitionRecords.readSteps(doc)));
  }

  @Override public List<SopDefinition> all() { return records.all(); }
  @Override public Optional<SopDefinition> find(String id, int version) { return records.find(id, version); }
  @Override public void register(SopDefinition definition) {
    records.register(definition.id(), definition.version(), definition,
        MongoDefinitionRecords.body(definition.name(), definition.steps()));
  }
}
