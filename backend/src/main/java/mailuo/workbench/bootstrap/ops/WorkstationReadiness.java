package mailuo.workbench.bootstrap.ops;

import com.mongodb.MongoException;
import com.mongodb.client.MongoDatabase;
import java.util.Map;
import org.bson.Document;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** 进程存活探针沿用 Actuator；工作站就绪还需能访问公司业务库。 */
@RestController
public final class WorkstationReadiness {
  private final MongoDatabase database;
  private final mailuo.workbench.platform.persistence.api.RelationalDatabase relational;

  public WorkstationReadiness(
      MongoDatabase database,
      mailuo.workbench.platform.persistence.api.RelationalDatabase relational) {
    this.database = database;
    this.relational = relational;
  }

  @GetMapping("/ready")
  public ResponseEntity<Map<String, String>> readiness() {
    try {
      database.runCommand(new Document("ping", 1));
      relational.transaction(
          c -> {
            try (var q = c.createStatement()) {
              q.execute("select 1");
            }
            return null;
          });
      return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("status", "UP"));
    } catch (MongoException
        | mailuo.workbench.platform.persistence.api.RelationalDatabase.Unavailable unavailable) {
      return ResponseEntity.status(503)
          .cacheControl(CacheControl.noStore())
          .body(Map.of("status", "DOWN"));
    }
  }
}
