package mailuo.workbench.business.knowledge;

import com.mongodb.client.MongoClients;
import java.time.Instant;
import java.util.*;
import mailuo.workbench.business.knowledge.adapter.out.mongo.MongoProjectMaterials;
import mailuo.workbench.business.knowledge.api.ProjectMaterials.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="MAILUO_DIRECTORY_TEST_MONGO", matches=".+")
class ProjectMaterialSizeMongoTests {
  @Test void legacyListAndDetailReadOnlyRecordedBlobSizeAndOmitUnknownValues() {
    try (var client = MongoClients.create(System.getenv("MAILUO_DIRECTORY_TEST_MONGO"))) {
      var db = client.getDatabase("mailuo_qa_archive_size_"+UUID.randomUUID().toString().replace("-",""));
      try {
        var json=JsonMapper.builder().build();
        var rows=db.getCollection("project_knowledge_documents");
        for (var id : List.of("known","zero","unknown","absent")) {
          var document = new Document(id,"project",1,"文件.txt","归档资料","资料",null,"短摘要",List.of("财务"),null,"owner",Instant.EPOCH);
          var data=json.createObjectNode();
          data.set("document",json.valueToTree(document));
          if (!id.equals("absent")) {
            var original=json.createObjectNode().put("sha256","0".repeat(64));
            if (!id.equals("unknown")) original.put("size",id.equals("known")?12345L:0L);
            data.set("original",original);
          }
          rows.insertOne(new org.bson.Document("_id",id).append("projectId","project").append("data",json.writeValueAsString(data)));
        }
        var archive=new MongoProjectMaterials(db,json);
        var list=archive.list("project");
        assertEquals(4,list.size());
        for (var d : list) {
          assertTrue(d.financeTagged());
          assertEquals(d,archive.document(d.id()).orElseThrow().document());
          if (d.id().equals("known")) assertEquals(12345L,d.sizeBytes());
          else if (d.id().equals("zero")) assertEquals(0L,d.sizeBytes());
          else {
            assertNull(d.sizeBytes());
            assertFalse(json.valueToTree(d).has("sizeBytes"));
            assertNull(archive.document(d.id()).orElseThrow().original());
          }
        }
      } finally { db.drop(); }
    }
  }
}
