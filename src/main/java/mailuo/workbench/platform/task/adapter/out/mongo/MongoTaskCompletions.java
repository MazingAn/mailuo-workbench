package mailuo.workbench.platform.task.adapter.out.mongo;

import static com.mongodb.client.model.Filters.*;
import static com.mongodb.client.model.Indexes.ascending;
import static com.mongodb.client.model.Projections.include;

import com.mongodb.ReadPreference;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.IndexOptions;
import java.time.Instant;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.function.Consumer;
import mailuo.workbench.platform.metrics.api.MonthlyMetricProvider;
import mailuo.workbench.platform.metrics.api.MonthlyMetrics;
import mailuo.workbench.platform.task.domain.WorkTask;
import org.bson.Document;

public final class MongoTaskCompletions implements MonthlyMetricProvider {
  public record CompletedTask(String taskId, String title, String ownerId, String organizationId,
                              Instant completedAt, long version) implements MonthlyMetrics.Evidence {}

  private static final String COMPLETE = WorkTask.Status.COMPLETED.name();
  private final MongoCollection<Document> tasks;

  public MongoTaskCompletions(MongoDatabase db) {
    tasks = db.withReadPreference(ReadPreference.primary()).getCollection("work_tasks");
  }

  public void initializeIndexes() {
    var completed = new IndexOptions().partialFilterExpression(eq("status", COMPLETE));
    tasks.createIndex(ascending("completedAt", "_id", "organizationId", "version"), completed);
    tasks.createIndex(ascending("ownerId", "completedAt", "_id", "organizationId", "version"), completed);
  }

  @Override
  public String code() { return "task-completions"; }

  @Override
  public void select(Period period, String ownerId, Consumer<Reference> selected) {
    var match = and(eq("status", COMPLETE), gte("completedAt", Date.from(period.startInclusive())),
        lt("completedAt", Date.from(period.endExclusive())), lte("completedAt", Date.from(period.asOf())));
    if (ownerId != null) match = and(match, eq("ownerId", ownerId));
    try (var rows = tasks.find(match).projection(include("_id", "organizationId", "version"))
        .batchSize(512).cursor()) {
      rows.forEachRemaining(row -> selected.accept(new Reference(row.getString("_id"),
          row.getString("organizationId"), row.get("version", Number.class).longValue())));
    }
  }

  @Override
  public List<CompletedTask> evidence(List<Reference> references) {
    if (references.isEmpty()) return List.of();
    var ids = references.stream().map(Reference::sourceId).toList();
    var found = new HashMap<String, CompletedTask>();
    for (var row : tasks.find(and(eq("status", COMPLETE), in("_id", ids)))
        .projection(include("title", "ownerId", "organizationId", "completedAt", "version"))) {
      var task = new CompletedTask(row.getString("_id"), row.getString("title"),
          row.getString("ownerId"), row.getString("organizationId"), row.getDate("completedAt").toInstant(),
          row.get("version", Number.class).longValue());
      found.put(task.taskId(), task);
    }
    return references.stream().map(ref -> {
      var task = found.get(ref.sourceId());
      if (task == null || task.version() != ref.version() || !task.organizationId().equals(ref.organizationId()))
        throw new IllegalStateException("无法读取统计所引用的已完成任务版本");
      return task;
    }).toList();
  }
}
