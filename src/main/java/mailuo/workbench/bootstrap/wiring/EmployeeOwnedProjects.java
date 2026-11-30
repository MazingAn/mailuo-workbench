package mailuo.workbench.bootstrap.wiring;

import java.util.ArrayList;
import java.util.List;
import mailuo.workbench.ai.conversation.api.ResourceContext.Label;
import mailuo.workbench.ai.conversation.api.ResourceContext.Ref;
import mailuo.workbench.ai.conversation.api.ResourceContext.Summary;
import mailuo.workbench.ai.conversation.application.AgentConversations;
import mailuo.workbench.ai.conversation.application.BusinessCapabilities;
import mailuo.workbench.ai.conversation.application.BusinessCapabilities.*;
import mailuo.workbench.ai.conversation.application.ResourceContexts;
import mailuo.workbench.ai.conversation.port.out.ResourceProvider;
import mailuo.workbench.business.projects.application.Projects;
import mailuo.workbench.platform.directory.api.WorkplacePeople;
import mailuo.workbench.platform.identity.api.Actor;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

@Component
final class EmployeeOwnedProjects implements BusinessCapabilities.Module, ResourceProvider {
  private static final int LIMIT = 8;
  private static final Definition DEFINITION = new Definition("project.owned_by_employee", "项目",
      "按项目档案的负责人字段列出指定员工负责的可见项目。参与项目、执行阶段和任务经办属于其他关系。",
      true, List.of("项目负责人的登记姓名或员工编号"), List.of(), Mode.READ, List.of(), List.of("EMPLOYEE"),
      List.of("项目名称","项目负责人姓名","项目负责人员工编号"));
  private final Projects projects;
  private final WorkplacePeople employees;
  private final ResourceProvider projectRecords;
  private record Relation(Summary list, Ref singleProject) {}

  EmployeeOwnedProjects(Projects projects, WorkplacePeople employees, @Qualifier("projectResourceProvider") ResourceProvider projectRecords) {
    this.projects = projects;
    this.employees = employees;
    this.projectRecords = projectRecords;
  }

  @Override public List<Registration> registrations() {
    return List.of(new Registration(DEFINITION, this::query));
  }

  private Result query(Request request) {
    var employee = request.target();
    if (employee == null || !"EMPLOYEE".equals(employee.kind()))
      return Result.issue(Status.NEEDS_INPUT, "请指定要核对项目负责关系的员工。");
    var relation = read(request.actor(), employee.id());
    var sources = new ArrayList<Ref>();
    sources.add(ResourceContexts.primaryEvidence(relation.list()));
    if (relation.singleProject() != null) {
      var project = projectRecords.primary(request.actor(), relation.singleProject().id());
      sources.add(relation.singleProject());
      sources.add(ResourceContexts.primaryEvidence(project));
    }
    return Result.read(relation.list().text(), sources);
  }

  @Override public String kind() { return "EMPLOYEE_OWNED_PROJECTS"; }
  @Override public List<Label> search(Actor actor, String query, int limit) { return List.of(); }

  @Override public Summary resolve(Actor actor, String employeeId) {
    return read(actor, employeeId).list();
  }

  private Relation read(Actor actor, String employeeId) {
    var person = employees.byExactNameOrId(actor, employeeId).stream()
        .filter(p -> p.id().equals(employeeId)).findFirst().orElseThrow(AgentConversations.Missing::new);
    var page = projects.ownedBy(actor, employeeId, LIMIT + 1);
    String name = person.name() + "（员工编号 " + person.id() + "）";
    String heading = "当前可见的项目档案中，" + name;
    var text = new StringBuilder(heading);
    var version = new ArrayList<String>(List.of(actor.employeeId(), employeeId));
    if (page.isEmpty()) {
      text.append("登记为项目负责人的项目有 0 个。");
    } else {
      if (page.size() > LIMIT) text.append("负责的项目超过 ").append(LIMIT).append(" 个，以下列出前 ").append(LIMIT).append(" 个。");
      else text.append("负责 ").append(page.size()).append(" 个项目。");
      for (var project : page.stream().limit(LIMIT).toList()) {
        version.add(project.id());
        text.append("\n- ").append(project.name().replaceAll("[\\p{Cntrl}\\s]+", " ").strip());
      }
    }
    var label = new Label(new Ref(kind(), employeeId), person.name() + "负责的项目", "项目档案 · 项目负责人",
        List.of("项目负责人"), AmountEvidenceVersion.of(version));
    return new Relation(new Summary(label, text.toString()), page.size() == 1 ? new Ref("PROJECT", page.getFirst().id()) : null);
  }
}
