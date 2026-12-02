package mailuo.workbench.bootstrap.http;

import jakarta.servlet.http.HttpServletRequest;
import java.util.concurrent.atomic.AtomicReference;
import java.util.List;
import mailuo.workbench.business.projects.application.GovernProjects;
import mailuo.workbench.business.projects.api.ProjectGovernance.AssignedTask;
import mailuo.workbench.bootstrap.ops.WorkstationDirectoryWriter;
import mailuo.workbench.bootstrap.ops.TaskWorkbench;
import mailuo.workbench.platform.directory.application.DirectoryAccess;
import mailuo.workbench.platform.directory.port.out.DirectoryAdminStore;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.application.*;
import mailuo.workbench.platform.task.application.WorkTasks;
import mailuo.workbench.platform.task.domain.WorkTask;
import org.springframework.web.bind.annotation.*;

@RestController
public final class WorkTaskController {
  private final WorkTasks tasks;
  private final GovernProjects governance;
  private final TaskWorkbench workbench;
  private final SessionAuthenticator identity;
  private final DirectoryAccess directory;
  private final WorkstationDirectoryWriter writer;

  public WorkTaskController(
      WorkTasks tasks,
      SessionAuthenticator identity,
      AccessControl access,
      DirectoryAdminStore store,
      WorkstationDirectoryWriter writer, TaskWorkbench workbench, GovernProjects governance) {
    this.tasks = tasks;
    this.identity = identity;
    this.directory = new DirectoryAccess(store, access);
    this.writer = writer;
    this.workbench = workbench;
    this.governance = governance;
  }

  private Actor actor(HttpServletRequest r) {
    return identity.currentActor(BearerSessionToken.from(r.getHeader("Authorization")));
  }

  public record Inbox(List<WorkTask> active, List<WorkTask> history, List<AssignedTask> governanceTasks) {}
  @GetMapping("/api/v1/me/tasks")
  public Inbox mine(HttpServletRequest r) {
    var actor = actor(r);
    var stored = tasks.forPerson(actor, actor.employeeId());
    var assigned = governance.assignedProjects(actor, "", Integer.MAX_VALUE).values().stream().flatMap(List::stream).toList();
    return new Inbox(stored.active(), stored.history(), assigned);
  }

  @GetMapping("/api/v1/tasks/{id}")
  public WorkTask detail(HttpServletRequest request, @PathVariable String id) {
    return writer.call(() -> tasks.read(actor(request), id));
  }

  public record Person(String personId) {}

  @GetMapping("/api/v1/tasks/workbench")
  public TaskWorkbench.Page workbench(HttpServletRequest r,
      @RequestParam(defaultValue = "IN_PROGRESS") WorkTask.Status status,
      @RequestParam(defaultValue = "0") int page) {
    return workbench.page(actor(r), status, page);
  }

  @PostMapping("/api/v1/admin/people/tasks")
  public WorkTasks.ByPerson person(HttpServletRequest r, @RequestBody Person body) {
    var actor = actor(r);
    directory.person(actor, "directory.read", body.personId());
    return tasks.forPerson(actor, body.personId());
  }

  public record Create(
      String id, String title, String sopId, String ownerId, String organizationId) {}

  @PostMapping("/api/v1/tasks/create")
  public WorkTask create(HttpServletRequest r, @RequestBody Create body) {
    var actor = actor(r);
    var result = new AtomicReference<WorkTask>();
    writer.run(
        () ->
            result.set(
                tasks.create(
                    actor,
                    body.id(),
                    body.title(),
                    body.sopId(),
                    body.ownerId(),
                    body.organizationId())));
    return result.get();
  }

  public record Change(String id, Long version, String ownerId, String organizationId) {}

  @PostMapping("/api/v1/tasks/transfer")
  public WorkTask transfer(HttpServletRequest r, @RequestBody Change body) {
    var result = new AtomicReference<WorkTask>();
    writer.run(
        () -> result.set(tasks.transfer(actor(r), body.id(), body.version(), body.ownerId())));
    return result.get();
  }

  @PostMapping("/api/v1/tasks/move")
  public WorkTask move(HttpServletRequest r, @RequestBody Change body) {
    var result = new AtomicReference<WorkTask>();
    writer.run(
        () -> result.set(tasks.move(actor(r), body.id(), body.version(), body.organizationId())));
    return result.get();
  }

  @PostMapping("/api/v1/tasks/complete")
  public WorkTask complete(HttpServletRequest r, @RequestBody Change body) {
    var result = new AtomicReference<WorkTask>();
    writer.run(() -> result.set(tasks.complete(actor(r), body.id(), body.version())));
    return result.get();
  }

  @PostMapping("/api/v1/tasks/expire")
  public WorkTask expire(HttpServletRequest r, @RequestBody Change body) {
    return writer.call(() -> tasks.expire(actor(r), body.id(), body.version()));
  }

  @PostMapping("/api/v1/tasks/archive")
  public WorkTask archive(HttpServletRequest r, @RequestBody Change body) {
    return writer.call(() -> tasks.archive(actor(r), body.id(), body.version()));
  }

  @PostMapping("/api/v1/tasks/delete")
  public WorkTask delete(HttpServletRequest r, @RequestBody Change body) {
    return writer.call(() -> tasks.delete(actor(r), body.id(), body.version()));
  }

  @PostMapping("/api/v1/tasks/restore")
  public WorkTask restore(HttpServletRequest r, @RequestBody Change body) {
    return writer.call(() -> tasks.restore(actor(r), body.id(), body.version()));
  }

  @PostMapping("/api/v1/tasks/reopen")
  public WorkTask reopen(HttpServletRequest r, @RequestBody Change body) {
    return writer.call(() -> tasks.reopen(actor(r), body.id(), body.version()));
  }
}
