package mailuo.workbench.platform.workflow.adapter.out.mongo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import java.util.List;
import mailuo.workbench.platform.workflow.api.SopDefinition;
import org.bson.Document;
import org.junit.jupiter.api.Test;

class MongoWorkflowSchemaTests {
  @Test
  void readsHistoricalUnitReferencesAndPreservesComponentVersions() {
    var legacy = new Document("steps", List.of(new Document("unitId", "sample").append("version", 1)));
    var original = new SopDefinition.Step("sample", 1);
    assertEquals(List.of(original), MongoDefinitionRecords.readSteps(legacy));
    var references = List.of(original, new SopDefinition.Step("sample", 4, SopDefinition.Kind.COMPONENT));
    assertEquals(references, MongoDefinitionRecords.readSteps(MongoDefinitionRecords.body("组合", references)));
  }
}
