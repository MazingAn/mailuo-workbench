package mailuo.workbench.platform.task.adapter.out.mongo;

import static com.mongodb.client.model.Filters.*;
import com.mongodb.client.model.Filters;
import static com.mongodb.client.model.Indexes.ascending;
import static com.mongodb.client.model.Sorts.*;
import static com.mongodb.client.model.Updates.*;

import com.mongodb.ErrorCategory;
import com.mongodb.MongoWriteException;
import com.mongodb.ReadPreference;
import com.mongodb.WriteConcern;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.FindOneAndUpdateOptions;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.ReturnDocument;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import mailuo.workbench.platform.directory.api.DirectoryReferenceGuard;
import mailuo.workbench.platform.task.api.ProjectWorkItems.Entry;
import mailuo.workbench.platform.task.api.ProjectWorkItems.Item;
import mailuo.workbench.platform.task.api.ProjectWorkItems.Source;
import mailuo.workbench.platform.task.api.ProjectWorkItems.State;
import mailuo.workbench.platform.task.api.ProjectTaskAssignments;
import mailuo.workbench.platform.task.domain.WorkTask;
import mailuo.workbench.platform.task.port.out.WorkTaskStore;
import org.bson.Document;
import org.bson.conversions.Bson;

public final class MongoWorkTasks implements WorkTaskStore, DirectoryReferenceGuard, ProjectTaskAssignments {
  private final MongoCollection<Document> tasks;

  public MongoWorkTasks(MongoDatabase database) {
    tasks =
        database
            .getCollection("work_tasks")
            .withReadPreference(ReadPreference.primary())
            .withWriteConcern(WriteConcern.MAJORITY);
  }

  public void initializeIndexes() {
    tasks.createIndex(ascending("ownerId", "projectId"),
        new IndexOptions().partialFilterExpression(Filters.exists("projectTask")));
    tasks.createIndex(ascending("history.toOwnerId"));
    tasks.createIndex(ascending("history.toOrganizationId"));
    tasks.createIndex(ascending("history.actorId"));
    tasks.createIndex(ascending("organizationId", "status", "_id"));
    tasks.createIndex(ascending("ownerId", "status", "_id"));
    tasks.createIndex(ascending("projectId", "createdAt", "_id"),
        new IndexOptions().partialFilterExpression(com.mongodb.client.model.Filters.exists("projectId")));
  }

  @Override
  public Optional<WorkTask> find(String id) {
    return Optional.ofNullable(tasks.find(eq("_id", id)).first()).map(MongoWorkTasks::task);
  }

  @Override
  public List<Assignment> assignments(Set<String> ids) {
    return tasks.find(in("_id", ids)).projection(new Document("ownerId", 1).append("organizationId", 1))
        .map(d -> new Assignment(d.getString("_id"), d.getString("organizationId"), d.getString("ownerId")))
        .into(new ArrayList<>());
  }

  @Override
  public List<WorkTask> page(String ownerId, List<String> organizations, WorkTask.Status status,
                             int offset, int limit) {
    var scope = or(eq("ownerId", ownerId), in("organizationId", organizations));
    return tasks.find(and(scope, eq("status", status.name())))
        .sort(com.mongodb.client.model.Sorts.ascending("_id"))
        .skip(offset).limit(limit).map(MongoWorkTasks::task).into(new ArrayList<>());
  }

  @Override
  public WorkTask create(WorkTask requested) {
    try {
      tasks.insertOne(document(requested));
      return requested;
    } catch (MongoWriteException ex) {
      if (ex.getError().getCategory() != ErrorCategory.DUPLICATE_KEY) throw ex;
      var existing = find(requested.id()).orElseThrow();
      if (!existing.sameCreation(requested)) throw new IllegalStateException("任务编号已被另一次创建使用");
      return existing;
    }
  }

  @Override public Item createProjectTask(WorkTask task, Item initial) {
    var row = document(task).append("projectId", initial.projectId())
        .append("projectTask", new Document("state", initial.state().name())
            .append("guidance", initial.guidance()).append("acceptanceCriteria", initial.acceptanceCriteria())
            .append("source", sourceDocument(initial.source()))
            .append("history", List.of(entryDocument(initial.history().getFirst()))));
    try {
      tasks.insertOne(row);
      return initial;
    } catch (MongoWriteException ex) {
      if (ex.getError().getCategory() != ErrorCategory.DUPLICATE_KEY) throw ex;
      return projectTask(task.id()).filter(existing -> existing.projectId().equals(initial.projectId())
          && existing.history().getFirst().actorId().equals(initial.history().getFirst().actorId())
          && existing.source().equals(initial.source()) && existing.ownerId().equals(initial.ownerId())
          && existing.organizationId().equals(initial.organizationId()) && existing.title().equals(initial.title())
          && existing.guidance().equals(initial.guidance()) && existing.acceptanceCriteria().equals(initial.acceptanceCriteria()))
          .orElseThrow(() -> new IllegalStateException("该资料来源已创建任务，请刷新核对"));
    }
  }

  @Override public Optional<Item> projectTask(String id) {
    return Optional.ofNullable(tasks.find(and(eq("_id", id), com.mongodb.client.model.Filters.exists("projectTask"))).first())
        .map(MongoWorkTasks::projectItem);
  }

  @Override public List<Item> projectTasks(String projectId) {
    return tasks.find(eq("projectId", projectId)).sort(com.mongodb.client.model.Sorts.ascending("createdAt", "_id"))
        .map(MongoWorkTasks::projectItem).into(new ArrayList<>());
  }

  private static Bson participatingTask() {
    return and(Filters.exists("projectTask"), ne("filing", WorkTask.Filing.DELETED.name()),
        in("status", WorkTask.Status.IN_PROGRESS.name(), WorkTask.Status.COMPLETED.name()),
        in("projectTask.state", State.IN_PROGRESS.name(), State.IN_REVIEW.name(), State.RETURNED.name(), State.PASSED.name()));
  }
  @Override public List<String> assignedProjectsAfter(String employeeId, String after, int limit) {
    var scope = and(eq("ownerId", employeeId), participatingTask(), gt("projectId", after));
    return tasks.aggregate(List.of(com.mongodb.client.model.Aggregates.match(scope),
        com.mongodb.client.model.Aggregates.group("$projectId"), com.mongodb.client.model.Aggregates.sort(ascending("_id")),
        com.mongodb.client.model.Aggregates.limit(limit))).map(row -> row.getString("_id")).into(new ArrayList<>());
  }

  @Override public List<Row> teamTasks(List<String> projectIds) {
    return tasks.find(and(in("projectId", projectIds), participatingTask()))
        .projection(com.mongodb.client.model.Projections.include("projectId", "title", "ownerId", "projectTask.state"))
        .sort(ascending("projectId", "createdAt", "_id")).map(row -> new Row(row.getString("projectId"),
            row.getString("title"), row.getString("ownerId"),
            State.valueOf(row.get("projectTask", Document.class).getString("state")))).into(new ArrayList<>());
  }

  @Override public boolean assignedTo(String projectId, String employeeId) {
    return tasks.find(and(eq("projectId", projectId), eq("ownerId", employeeId), participatingTask()))
        .projection(new Document("_id", 1)).first() != null;
  }

  @Override public Item changeProjectTask(Item current, Entry entry) {
    var change = switch (entry.state()) {
      case IN_REVIEW -> WorkTask.Change.SUBMITTED_FOR_REVIEW;
      case RETURNED -> WorkTask.Change.REVIEW_RETURNED;
      case PASSED -> WorkTask.Change.COMPLETED;
      case IN_PROGRESS -> throw new IllegalArgumentException("任务已经创建");
    };
    var event = new WorkTask.Event(change, entry.actorId(), current.ownerId(), current.ownerId(),
        current.organizationId(), current.organizationId(), entry.at());
    var changes = new ArrayList<>(List.of(
        set("projectTask.state", entry.state().name()), push("projectTask.history", entryDocument(entry)),
        push("history", eventDocument(event)), set("updatedAt", date(entry.at())), inc("version", 1L)));
    if (entry.state() == State.PASSED) {
      changes.add(set("status", WorkTask.Status.COMPLETED.name()));
      changes.add(set("completedAt", date(entry.at())));
      changes.add(set("completionVersion", current.version() + 1));
    }
    var updated = tasks.findOneAndUpdate(and(eq("_id", current.id()), eq("version", current.version()),
            eq("projectTask.state", current.state().name()), eq("status", WorkTask.Status.IN_PROGRESS.name())),
        combine(changes), new FindOneAndUpdateOptions().returnDocument(ReturnDocument.AFTER));
    if (updated == null) throw new IllegalStateException("任务已改变，请刷新后重试");
    return projectItem(updated);
  }

  private static Document sourceDocument(Source source) {
    var snapshot = new Document("documentVersion", source.documentVersion()).append("documentTitle", source.documentTitle())
        .append("sourceKey", source.sourceKey()).append("sourceTitle", source.sourceTitle()).append("sourceText", source.sourceText());
    if (source.parentTaskId() != null)
      snapshot.append("parentTaskId", source.parentTaskId()).append("parentDocumentVersion", source.parentDocumentVersion());
    return snapshot;
  }

  private static Document entryDocument(Entry entry) {
    return new Document("state", entry.state().name()).append("actorId", entry.actorId())
        .append("note", entry.note()).append("at", date(entry.at()));
  }

  private static Item projectItem(Document row) {
    var project = row.get("projectTask", Document.class);
    var source = project.get("source", Document.class);
    var entries = project.getList("history", Document.class).stream().map(e -> new Entry(State.valueOf(e.getString("state")),
        e.getString("actorId"), e.getString("note"), instant(e, "at"))).toList();
    return new Item(row.getString("_id"), row.getString("projectId"), row.getString("title"), project.getString("guidance"),
        project.getString("acceptanceCriteria"), row.getString("ownerId"), row.getString("organizationId"),
        new Source(source.getLong("documentVersion"), source.getString("documentTitle"), source.getString("sourceKey"),
            source.getString("sourceTitle"), source.getString("sourceText"), source.getString("parentTaskId"),
            source.getLong("parentDocumentVersion")),
        State.valueOf(project.getString("state")), row.getLong("version"), entries, instant(row, "createdAt"), instant(row, "updatedAt"));
  }

  @Override
  public void saveChange(WorkTask next, long expectedVersion) {
    var event = next.history().getLast();
    var changes = new ArrayList<>(List.of(
        set("ownerId", next.ownerId()),
        set("organizationId", next.organizationId()),
        set("status", next.status().name()),
        set("filing", next.filing().name()),
        set("updatedAt", date(next.updatedAt())),
        set("completedAt", date(next.completedAt())),
        inc("version", 1L),
        push("history", eventDocument(event))));
    if (event.type() == WorkTask.Change.COMPLETED) {
      changes.add(set("completionVersion", next.version()));
    } else if (next.status() == WorkTask.Status.COMPLETED) {
      // 旧记录没有单独的办结版本，首次收纳前的版本即原办结版本。
      changes.add(min("completionVersion", expectedVersion));
    } else if (event.type() == WorkTask.Change.REOPENED) {
      changes.add(unset("completionVersion"));
    }
    var changed = tasks.updateOne(and(eq("_id", next.id()), eq("version", expectedVersion), eq("projectId", null)), combine(changes));
    if (changed.getMatchedCount() == 0) throw new IllegalStateException("任务已改变，请刷新后重试");
  }

  @Override
  public List<WorkTask> ownedAtAnyTime(String personId) {
    return tasks
        .find(eq("history.toOwnerId", personId))
        .sort(orderBy(descending("updatedAt"), com.mongodb.client.model.Sorts.ascending("_id")))
        .map(MongoWorkTasks::task)
        .into(new ArrayList<>());
  }

  @Override
  public void checkPersonDeletion(String id) {
    // CREATED records the creator as actor and initial owner as recipient. Later handovers retain
    // all recipients.
    if (exists(or(eq("history.toOwnerId", id), eq("history.actorId", id))))
      throw new IllegalStateException("该员工已关联任务或任务履历");
  }

  @Override
  public void checkOrganizationDeletion(String id) {
    if (exists(eq("history.toOrganizationId", id)))
      throw new IllegalStateException("该部门已关联任务或任务移交履历");
  }

  private boolean exists(Bson filter) {
    return tasks.find(filter).projection(new Document("_id", 1)).first() != null;
  }

  private static Document document(WorkTask t) {
    return new Document("_id", t.id())
        .append("title", t.title())
        .append("sopId", t.sopId())
        .append("creatorId", t.creatorId())
        .append("ownerId", t.ownerId())
        .append("organizationId", t.organizationId())
        .append("status", t.status().name())
        .append("filing", t.filing().name())
        .append("createdAt", date(t.createdAt()))
        .append("updatedAt", date(t.updatedAt()))
        .append("completedAt", date(t.completedAt()))
        .append("dueAt", date(t.dueAt()))
        .append("version", t.version())
        .append("history", t.history().stream().map(MongoWorkTasks::eventDocument).toList());
  }

  private static Document eventDocument(WorkTask.Event e) {
    return new Document("type", e.type().name())
        .append("actorId", e.actorId())
        .append("fromOwnerId", e.fromOwnerId())
        .append("toOwnerId", e.toOwnerId())
        .append("fromOrganizationId", e.fromOrganizationId())
        .append("toOrganizationId", e.toOrganizationId())
        .append("at", date(e.at()));
  }

  private static WorkTask task(Document d) {
    return new WorkTask(
        d.getString("_id"),
        d.getString("title"),
        d.getString("sopId"),
        d.getString("creatorId"),
        d.getString("ownerId"),
        d.getString("organizationId"),
        WorkTask.Status.valueOf(d.getString("status")),
        WorkTask.Filing.valueOf(d.get("filing", WorkTask.Filing.INBOX.name())),
        instant(d, "createdAt"),
        instant(d, "updatedAt"),
        instant(d, "completedAt"),
        instant(d, "dueAt"),
        d.getLong("version"),
        d.getList("history", Document.class).stream().map(MongoWorkTasks::event).toList(), d.getString("projectId"));
  }

  private static WorkTask.Event event(Document d) {
    return new WorkTask.Event(
        WorkTask.Change.valueOf(d.getString("type")),
        d.getString("actorId"),
        d.getString("fromOwnerId"),
        d.getString("toOwnerId"),
        d.getString("fromOrganizationId"),
        d.getString("toOrganizationId"),
        instant(d, "at"));
  }

  private static Date date(Instant t) {
    return t == null ? null : Date.from(t);
  }

  private static Instant instant(Document d, String key) {
    Date value = d.getDate(key);
    return value == null ? null : value.toInstant();
  }
}
