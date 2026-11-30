package mailuo.workbench.platform.workflow.adapter.out.mongo;

import com.mongodb.client.MongoDatabase;
import java.util.List;
import java.util.Optional;
import mailuo.workbench.platform.workflow.api.ComponentDefinition;
import mailuo.workbench.platform.workflow.api.ComponentDefinitions;

public final class MongoComponentDefinitions implements ComponentDefinitions {
  private final MongoDefinitionRecords<ComponentDefinition> records;

  public MongoComponentDefinitions(MongoDatabase database) {
    records = new MongoDefinitionRecords<>(database, "component_definitions", "componentId", doc -> new ComponentDefinition(
        doc.getString("componentId"), doc.getInteger("version"), doc.getString("name"),
        doc.getString("inputType"), doc.getString("outputType"), MongoDefinitionRecords.readSteps(doc),
        doc.getString("capabilityId")));
  }

  @Override public List<ComponentDefinition> all() { return records.all(); }
  @Override public Optional<ComponentDefinition> find(String id, int version) { return records.find(id, version); }
  @Override public void register(ComponentDefinition definition) {
    var body = MongoDefinitionRecords.body(definition.name(), definition.steps())
        .append("inputType", definition.inputType()).append("outputType", definition.outputType());
    if (definition.capabilityId() != null) body.append("capabilityId", definition.capabilityId());
    records.register(definition.id(), definition.version(), definition, body);
  }
}
