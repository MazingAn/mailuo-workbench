package mailuo.workbench.business.projects.application;

import java.util.*;
import java.util.stream.Collectors;
import mailuo.workbench.business.projects.api.MyProject.*;
import mailuo.workbench.business.projects.api.ProjectFile.Project;
import mailuo.workbench.business.projects.port.out.ProjectExecutionStore;
import mailuo.workbench.business.projects.port.out.ProjectStore;
import mailuo.workbench.platform.directory.api.DirectoryRoster;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.task.api.ProjectTaskAssignments;
import mailuo.workbench.platform.task.api.ProjectTaskAssignments.Row;

public final class MyProjects {
  private final ProjectStore projects;
  private final ProjectExecutionStore plans;
  private final ProjectTaskAssignments tasks;
  private final DirectoryRoster directory;
  private final GovernProjects governance;

  public MyProjects(ProjectStore projects, ProjectExecutionStore plans, ProjectTaskAssignments tasks, DirectoryRoster directory,
                    GovernProjects governance) {
    this.projects = projects;
    this.plans = plans;
    this.tasks = tasks;
    this.directory = directory;
    this.governance = governance;
  }

  public boolean participates(Actor actor, String projectId) {
    var project = projects.find(projectId);
    if (project.isEmpty()) return false;
    String me = actor.employeeId();
    return me.equals(project.get().information().ownerId()) || plans.find(projectId)
        .stream().flatMap(plan -> plan.steps().stream()).anyMatch(step -> me.equals(step.ownerId()))
        || tasks.assignedTo(projectId, me) || !governance.assignedTasks(actor, projectId).isEmpty();
  }

  public Page list(Actor actor, String after, int limit) {
    if (limit < 1 || limit > 50 || (after != null && after.length() > 128))
      throw new IllegalArgumentException("项目分页无效");
    String cursor = after == null ? "" : after;
    String me = actor.employeeId();
    var candidates = new TreeSet<String>();
    projects.ownedAfter(me, cursor, limit + 1).stream().map(Project::id).forEach(candidates::add);
    candidates.addAll(plans.assignedAfter(me, cursor, limit + 1));
    candidates.addAll(tasks.assignedProjectsAfter(me, cursor, limit + 1));
    var mine = governance.assignedProjects(actor, cursor, limit + 1);
    candidates.addAll(mine.keySet());
    if (candidates.isEmpty()) return new Page(List.of(), null);

    var ids = candidates.stream().limit(limit).toList();
    var saved = plans.findAll(ids);
    var team = tasks.teamTasks(ids);
    var byProject = team.stream().collect(Collectors.groupingBy(Row::projectId));
    var names = directory.personNames(team.stream().map(Row::ownerId).distinct().toList());
    var items = new ArrayList<Item>();
    for (var project : projects.findAll(ids)) {
      var info = project.information();
      var plan = saved.get(project.id());
      var rows = byProject.getOrDefault(project.id(), List.of());
      var myStages = plan == null ? List.<Stage>of() : plan.steps().stream().filter(step -> me.equals(step.ownerId()))
          .map(step -> new Stage(step.title(), step.state())).toList();
      var roles = new ArrayList<Role>();
      if (me.equals(info.ownerId())) roles.add(Role.PROJECT_OWNER);
      if (!myStages.isEmpty()) roles.add(Role.STAGE_OWNER);
      var governed = mine.getOrDefault(project.id(), List.of());
      if (!governed.isEmpty() || rows.stream().anyMatch(row -> me.equals(row.ownerId()))) roles.add(Role.TASK_OWNER);
      if (roles.isEmpty()) continue;
      var progress = plan == null || plan.steps().isEmpty() ? null : ExecuteProjects.progress(plan);
      var teamTasks = rows.stream().map(row -> new Task(row.title(), names.getOrDefault(row.ownerId(), "未登记姓名"),
          row.state(), me.equals(row.ownerId()))).toList();
      items.add(new Item(project.id(), info.name(), info.status(), List.copyOf(roles),
          progress == null ? null : progress.percent(),
          progress == null || progress.next() == null ? null : progress.next().title(), myStages, teamTasks, governed));
    }
    return new Page(List.copyOf(items), candidates.size() > limit ? ids.getLast() : null);
  }
}
