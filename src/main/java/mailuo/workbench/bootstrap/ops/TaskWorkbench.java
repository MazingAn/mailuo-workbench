package mailuo.workbench.bootstrap.ops;

import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HashMap;
import java.util.List;
import mailuo.workbench.platform.directory.port.out.DirectoryAdminStore;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.task.application.WorkTasks;
import mailuo.workbench.platform.task.domain.WorkTask;
import mailuo.workbench.platform.task.port.out.WorkTaskStore;

/** 按当前会话组成任务页。档案维护与任务派发分别授权。 */
public final class TaskWorkbench {
  public record Department(String id, String displayName, boolean canManage, boolean canCreateOwn) {}
  public record Item(String id, String title, String organizationId, String ownerId, String ownerName, String sopId,
                     long version, java.time.Instant dueAt, boolean canEdit, String projectId) {}
  public record Page(List<Department> organizations, List<DirectoryAdminStore.Assignee> people,
                     List<Item> tasks, boolean hasMore) {}

  private static final int PAGE_SIZE = 30;
  private final DirectoryAdminStore directory;
  private final WorkTasks tasks;
  private final WorkTaskStore store;
  private final Clock clock;

  public TaskWorkbench(DirectoryAdminStore directory, WorkTasks tasks, WorkTaskStore store, Clock clock) {
    this.directory = directory;
    this.tasks = tasks;
    this.store = store;
    this.clock = clock;
  }

  public Page page(Actor actor, WorkTask.Status status, int page) {
    if (page < 0 || page > Integer.MAX_VALUE / PAGE_SIZE) throw new IllegalArgumentException("任务页码无效");
    var me = actor.employeeId();
    var own = new HashSet<String>();
    directory.homeOrganizationOf(me).ifPresent(own::add);
    directory.appointmentsAt(me, clock.instant()).forEach(a -> own.add(a.organizationId()));
    var departments = new ArrayList<Department>();
    var readable = new ArrayList<String>();
    for (var org : directory.allOrganizations()) {
      boolean read = tasks.canRead(actor, org.id(), null);
      boolean manage = tasks.canManage(actor, org.id(), null);
      if (read) readable.add(org.id());
      if (read || own.contains(org.id()))
        departments.add(new Department(org.id(), org.displayName(), manage, manage || own.contains(org.id())));
    }
    var managed = departments.stream().filter(Department::canManage).map(Department::id).toList();
    var people = directory.availableAssignees(me, managed, tasks.canManage(actor, null, null));
    var names = new HashMap<String, String>();
    people.forEach(p -> names.put(p.id(), p.displayName()));
    var records = store.page(me, readable, status, page * PAGE_SIZE, PAGE_SIZE + 1);
    var items = records.stream().limit(PAGE_SIZE)
        .map(t -> new Item(t.id(), t.title(), t.organizationId(), t.ownerId(),
            names.computeIfAbsent(t.ownerId(), id -> directory.findPerson(id).map(p -> p.displayName()).orElse(id)),
            t.sopId(), t.version(), t.dueAt(),
            t.getProjectId() == null && t.status() == WorkTask.Status.IN_PROGRESS
                && (me.equals(t.ownerId()) || tasks.canManage(actor, t.organizationId(), t.ownerId())), t.getProjectId()))
        .toList();
    return new Page(List.copyOf(departments), people, items, records.size() > PAGE_SIZE);
  }
}
