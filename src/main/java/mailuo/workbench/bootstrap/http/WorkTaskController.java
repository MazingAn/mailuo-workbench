package mailuo.workbench.bootstrap.http;

import jakarta.servlet.http.HttpServletRequest;
import java.util.concurrent.atomic.AtomicReference;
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
  private final TaskWorkbench workbench;
  private final SessionAuthenticator identity;
  private final DirectoryAccess directory;
  private final WorkstationDirectoryWriter writer;

  public WorkTaskController(
      WorkTasks tasks,
      SessionAuthenticator identity,
      AccessControl access,
      DirectoryAdminStore store,
      WorkstationDirectoryWriter writer, TaskWorkbench workbench) {
    this.tasks = tasks;
    this.identity = identity;
    this.directory = new DirectoryAccess(store, access);
    this.writer = writer;
    this.workbench = workbench;
  }

  private Actor actor(HttpServletRequest r) {
    return identity.currentActor(BearerSessionToken.from(r.getHeader("Authorization")));
  }

  @GetMapping("/api/v1/me/tasks")
  public WorkTasks.ByPerson mine(HttpServletRequest r) {
    var actor = actor(r);
    return tasks.forPerson(actor, actor.employeeId());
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
}
