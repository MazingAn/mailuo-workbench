package mailuo.workbench.business.contracts.application;

import static org.junit.jupiter.api.Assertions.*;
import com.mongodb.client.MongoClients;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import mailuo.workbench.business.contracts.api.ContractIntake.*;
import mailuo.workbench.business.contracts.adapter.out.mongo.MongoContractAgentSessions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import tools.jackson.databind.json.JsonMapper;

@EnabledIfEnvironmentVariable(named = "MAILUO_DIRECTORY_TEST_MONGO", matches = ".+")
class ContractOcrGeometryMongoTests {
  @Test void geometrySurvivesReconnectAndSinglePageRetryWithoutLeakingOrEnteringModelBatches() {
    String name = "mailuo_qa_ocr_geometry_" + UUID.randomUUID().toString().replace("-", "");
    try (var client = MongoClients.create(System.getenv("MAILUO_DIRECTORY_TEST_MONGO"))) {
      var db = client.getDatabase(name);
      try {
        var json = JsonMapper.builder().build(); var clock = Clock.systemUTC();
        var sessions = new MongoContractAgentSessions(db, json, clock); var id = UUID.randomUUID();
        sessions.start(id, "owner", null);
        var region = new OcrRegion("合同总金额人民币128万元", .98,
            List.of(List.of(List.of(.1,.2),List.of(.6,.2),List.of(.6,.25),List.of(.1,.25))));
        var one = new OcrPage(1, 2400, 3200, List.of(region)); var two = new OcrPage(2, 3200, 2400, List.of(region));
        var progress = new ExtractionProgress("complete", 2, 2, 1, 1, List.of(), List.of());
        var source = new AgentSource(new Preview(null, List.of(), null), List.of(new TextBatch("第1页","第2页","合同总金额人民币128万元")));
        sessions.saveSource(id, "owner", new ExtractionResult(id, progress, source, Map.of(1,one,2,two)), true);
        var reconnected = new MongoContractAgentSessions(db, json, clock);
        assertEquals(one, reconnected.ocrPage(id,"owner",1));
        assertThrows(IllegalArgumentException.class, () -> reconnected.ocrPage(id,"other",1));
        assertEquals(source.batches(), reconnected.source(id,"owner").source().batches());
        var revised = new OcrPage(2,4000,3000,List.of());
        reconnected.saveSource(id,"owner",new ExtractionResult(id,progress,source,Map.of(2,revised)),true);
        assertEquals(one,reconnected.ocrPage(id,"owner",1));
        assertEquals(revised,reconnected.ocrPage(id,"owner",2));
        assertNull(reconnected.ocrPage(id,"owner",3));
        reconnected.saveOcrPage(id, "owner", one);
        assertEquals(one, reconnected.ocrPage(id, "owner", 1));
        assertThrows(IllegalArgumentException.class, () -> reconnected.saveOcrPage(id, "other", one));
        reconnected.associate(id,"owner","customer");
        assertEquals(0,db.getCollection("contract_intake_agent_ocr_pages").countDocuments(new org.bson.Document("expiresAt", new org.bson.Document("$exists", true))));
        // Old records have no coordinates and remain readable.
        var old = UUID.randomUUID(); reconnected.start(old,"owner",null);
        reconnected.saveSource(old,"owner",new ExtractionResult(old,progress,source),true);
        assertNull(reconnected.ocrPage(old,"owner",1));
      } finally { db.drop(); }
    }
  }
}
