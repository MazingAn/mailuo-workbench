package mailuo.workbench.platform.task.adapter.out.mongo;

import static com.mongodb.client.model.Filters.*;
import com.mongodb.ReadPreference;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import mailuo.workbench.platform.task.api.MeetingWorkItems;
import mailuo.workbench.platform.task.domain.WorkTask;
import mailuo.workbench.platform.task.port.out.WorkTaskStore;
import org.bson.Document;

public final class MongoMeetingWorkItems implements MeetingWorkItems {
  private final MongoCollection<Document> rows;
  private final WorkTaskStore tasks;
  private final Clock clock;
  public MongoMeetingWorkItems(MongoDatabase database, WorkTaskStore tasks, Clock clock) {
    rows = database.getCollection("work_tasks").withReadPreference(ReadPreference.primary());
    this.tasks = tasks;
    this.clock = clock;
  }
  public Load workload(List<String> employees) {
    var due = new ArrayList<Instant>();
    int open = 0;
    // 老待办无 filing 字段，语义是 INBOX。
    var filter = and(in("ownerId", employees), eq("status", "IN_PROGRESS"),
        or(eq("filing", "INBOX"), eq("filing", null)));
    try (var cursor = rows.find(filter).projection(new Document("dueAt", 1)).iterator()) {
      while (cursor.hasNext()) {
        var date = cursor.next().getDate("dueAt");
        open++;
        if (date != null) due.add(date.toInstant());
      }
    }
    return new Load(open, List.copyOf(due));
  }
  public void deliver(String taskId, String title, String confirmedBy, String ownerId, String organizationId, Instant dueAt) {
    if (!taskId.startsWith(PREFIX)) throw new IllegalArgumentException("会议任务编号无效");
    tasks.create(WorkTask.create(taskId, title, null, confirmedBy, ownerId, organizationId, clock.instant(), dueAt));
  }
}
