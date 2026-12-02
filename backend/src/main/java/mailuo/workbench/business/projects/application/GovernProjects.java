package mailuo.workbench.business.projects.application;

import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;
import mailuo.workbench.business.projects.api.ProjectExecution.Step;
import mailuo.workbench.business.projects.api.ProjectFile.Project;
import mailuo.workbench.business.projects.api.ProjectGovernance.*;
import mailuo.workbench.business.projects.domain.GovernanceRules;
import mailuo.workbench.business.projects.port.out.GovernanceJournal;
import mailuo.workbench.business.projects.port.out.GovernanceJournal.Revision;
import mailuo.workbench.business.projects.port.out.GovernanceMaterials;
import mailuo.workbench.platform.directory.api.DirectoryRoster;
import mailuo.workbench.platform.identity.api.AccessDenied;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.task.api.ProjectTaskAssignments;

public final class GovernProjects {
  private final Projects projects;
  private final ExecuteProjects execution;
  private final GovernanceJournal journal;
  private final GovernanceMaterials materials;
  private final DirectoryRoster directory;
  private final ProjectTaskAssignments tasks;
  private final Clock clock;

  public GovernProjects(Projects projects, ExecuteProjects execution, GovernanceJournal journal, GovernanceMaterials materials,
                        DirectoryRoster directory, ProjectTaskAssignments tasks, Clock clock) {
    this.projects = projects;
    this.execution = execution;
    this.journal = journal;
    this.materials = materials;
    this.directory = directory;
    this.tasks = tasks;
    this.clock = clock;
  }

  private static boolean archived(Project project) {
    return project.information().status() == mailuo.workbench.business.projects.api.ProjectFile.Status.ARCHIVED;
  }

  private boolean ownerHandles(Actor actor, Edit e) {
    return e != null && e.kind() == Kind.TASK && e.ownerId().equals(actor.employeeId())
        && !directory.unavailableForWork(actor.employeeId());
  }

  private Item item(Actor actor, Project project, List<Revision> history) {
    var last = history.getLast();
    var e = last.edit();
    var events = history.stream().map(r -> new Event(r.version(), r.edit().status(), r.actorId(), r.at(), r.edit().note(),
        r.edit().title(), r.edit().stageId(), r.edit().materialIds())).toList();
    return new Item(last.itemId(), last.projectId(), e.kind(), e.title(), e.description(), e.status(), e.ownerId(), e.dueOn(),
        e.stageId(), e.materialIds(), e.materialRequired(), last.version(), events,
        !archived(project) && e.status() != Status.DONE && ownerHandles(actor, e));
  }

  private static Set<String> referenced(List<Revision> history) {
    return history.stream().flatMap(r -> r.edit().materialIds().stream()).collect(Collectors.toSet());
  }

  private static void role(Map<String, Set<String>> roles, String id, String role) {
    if (id != null) roles.computeIfAbsent(id, key -> new LinkedHashSet<>()).add(role);
  }

  public List<AssignedTask> assignedTasks(Actor actor, String projectId) {
    if (directory.unavailableForWork(actor.employeeId())) return List.of();
    Project project;
    try { project = projects.requireReadable(actor, projectId); }
    catch (mailuo.workbench.business.projects.api.ProjectReferences.Missing hidden) { return List.of(); }
    var histories = journal.list(projectId).stream().collect(Collectors.groupingBy(Revision::itemId));
    var mine = histories.values().stream().filter(history -> {
      var last = history.getLast().edit();
      return last.kind() == Kind.TASK && last.ownerId().equals(actor.employeeId());
    }).toList();
    var references = mine.stream().flatMap(history -> referenced(history).stream()).collect(Collectors.toSet());
    Set<String> visible;
    try { visible = materials.visible(actor, projectId, references); }
    catch (AccessDenied hidden) { visible = Set.of(); }
    var assigned = new ArrayList<AssignedTask>();
    for (var history : mine) {
      if (!visible.containsAll(referenced(history))) continue;
      var first = history.getFirst();
      var last = history.getLast();
      var e = last.edit();
      assigned.add(new AssignedTask(last.itemId(), projectId, project.information().name(), e.title(), e.ownerId(), e.status(),
          e.dueOn(), last.version(), first.actorId(), first.at(), last.at(), archived(project)));
    }
    assigned.sort(Comparator.comparing(AssignedTask::updatedAt).reversed().thenComparing(AssignedTask::itemId));
    return List.copyOf(assigned);
  }

  public Map<String,List<AssignedTask>> assignedProjects(Actor actor, String after, int limit) {
    var found = new LinkedHashMap<String,List<AssignedTask>>();
    if (directory.unavailableForWork(actor.employeeId())) return found;
    String cursor = after;
    while (found.size() < limit) {
      var page = journal.ownerProjectsAfter(actor.employeeId(), cursor, 64);
      for (var projectId : page) {
        var visible = assignedTasks(actor, projectId);
        if (!visible.isEmpty()) found.put(projectId, visible);
        if (found.size() == limit) break;
      }
      if (page.size() < 64) break;
      cursor = page.getLast();
    }
    return found;
  }

  public View open(Actor actor, String projectId) {
    var project = projects.requireReadable(actor, projectId);
    var history = journal.list(projectId);
    Set<String> visible;
    try { visible = materials.visible(actor, projectId, referenced(history)); }
    catch (AccessDenied hidden) { visible = Set.of(); }
    var grouped = history.stream().collect(Collectors.groupingBy(Revision::itemId, LinkedHashMap::new, Collectors.toList()));
    var items = new ArrayList<Item>();
    var roles = new LinkedHashMap<String, Set<String>>();
    role(roles, project.information().ownerId(), "PROJECT_OWNER");
    execution.open(actor, projectId).plan().steps().forEach(step -> role(roles, step.ownerId(), "STAGE_OWNER"));
    tasks.teamTasks(List.of(projectId)).forEach(task -> role(roles, task.ownerId(), "TASK_OWNER"));
    for (var revisions : grouped.values()) {
      if (!visible.containsAll(referenced(revisions))) continue;
      var item = item(actor, project, revisions);
      items.add(item);
      role(roles, item.ownerId(), item.kind() == Kind.TASK ? "TASK_OWNER" : "ITEM_OWNER");
    }
    items.sort(Comparator.comparing((Item i) -> i.history().getLast().at()).reversed().thenComparing(Item::id));
    var names = directory.personNames(roles.keySet());
    var members = roles.entrySet().stream()
        .map(entry -> new Member(entry.getKey(), names.getOrDefault(entry.getKey(), entry.getKey()), List.copyOf(entry.getValue()))).toList();
    return new View(List.copyOf(items), members, !archived(project) && projects.canManage(actor, project));
  }

  private static boolean sameTaskAssignment(Edit saved, Edit change) {
    return saved.kind() == change.kind() && saved.title().equals(change.title())
        && Objects.equals(saved.description(), change.description()) && saved.ownerId().equals(change.ownerId())
        && Objects.equals(saved.dueOn(), change.dueOn()) && Objects.equals(saved.stageId(), change.stageId())
        && saved.materialRequired() == change.materialRequired();
  }

  private boolean assignable(Actor actor, Project project, String owner, List<Step> steps) {
    if (directory.findPerson(owner).isEmpty() || directory.unavailableForWork(owner)) return false;
    if (!projects.canRead(owner.equals(actor.employeeId()) ? actor : new Actor(owner), project)) return false;
    return owner.equals(project.information().ownerId()) || steps.stream().anyMatch(step -> owner.equals(step.ownerId()))
        || tasks.assignedTo(project.id(), owner) || projects.owners(actor, project.information().organizationId(), "")
            .stream().anyMatch(person -> owner.equals(person.id()));
  }

  private Optional<Item> replay(Actor actor, Project project, List<Revision> history, Edit request) {
    for (int i = 0; i < history.size(); i++) {
      var prior = history.get(i);
      if (!prior.edit().requestId().equals(request.requestId())) continue;
      if (!prior.actorId().equals(actor.employeeId()) || !prior.edit().equals(request))
        throw new IllegalStateException("该办理请求号已用于不同的内容");
      return Optional.of(item(actor, project, history.subList(0, i+1)));
    }
    return Optional.empty();
  }

  private void requireVisible(Actor actor, String projectId, Set<String> ids) {
    if (!ids.isEmpty() && !materials.visible(actor, projectId, ids).containsAll(ids)) throw new AccessDenied();
  }

  public Item save(Actor actor, String projectId, String itemId, Edit input) {
    var project = projects.requireReadable(actor, projectId);
    GovernanceRules.identifier(itemId, "事项编号");
    var history = journal.history(projectId, itemId);
    Edit previous = history.isEmpty() ? null : history.getLast().edit();
    boolean manager = projects.canManage(actor, project);
    if (!manager && !ownerHandles(actor, previous)) throw new AccessDenied();
    requireVisible(actor, projectId, referenced(history));
    var change = GovernanceRules.normalize(input);
    var replay = replay(actor, project, history, change);
    if (replay.isPresent()) return replay.get();
    if (archived(project)) throw new IllegalStateException("已归档项目无法修改治理事项");
    if (!manager && (!sameTaskAssignment(previous, change) || previous.status() == Status.DONE)) throw new AccessDenied();
    long version = history.isEmpty() ? 0 : history.getLast().version();
    if (change.version() != version) throw new IllegalStateException("治理事项已更新，请刷新后核对");
    GovernanceRules.transition(previous, change);
    var steps = execution.open(actor, projectId).plan().steps();
    if (change.stageId() != null && steps.stream().noneMatch(step -> step.id().equals(change.stageId())))
      throw new IllegalArgumentException("请选择本项目的阶段");
    if ((previous == null || !previous.ownerId().equals(change.ownerId())) && !assignable(actor, project, change.ownerId(), steps))
      throw new IllegalArgumentException("负责人须为有权阅读本项目的可分配员工");
    requireVisible(actor, projectId, Set.copyOf(change.materialIds()));
    var revision = new Revision(projectId, itemId, change, actor.employeeId(), Instant.ofEpochMilli(clock.millis()));
    if (!journal.append(revision)) {
      var concurrent = journal.history(projectId, itemId);
      requireVisible(actor, projectId, referenced(concurrent));
      return replay(actor, project, concurrent, change).orElseThrow(() -> new IllegalStateException("事项编号或版本已被使用，请重新读取"));
    }
    var committed = new ArrayList<>(history);
    committed.add(revision);
    return item(actor, project, committed);
  }
}
