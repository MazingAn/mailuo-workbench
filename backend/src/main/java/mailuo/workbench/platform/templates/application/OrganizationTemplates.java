package mailuo.workbench.platform.templates.application;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;

/** 工作站启动时发布的组织架构模板目录。模板内编号只用于描述草稿及其上下级关系。 */
public final class OrganizationTemplates {
  public record Department(
      String id, String displayName, String parentOrganizationId, String responsibilities) {}

  public record Template(
      String id, String name, String description, int version, List<Department> departments) {
    public Template {
      if (departments != null) departments = List.copyOf(departments);
    }
  }

  private final List<Template> published;

  public OrganizationTemplates(List<Template> templates) {
    published = List.copyOf(templates);
    var ids = new HashSet<String>();
    for (var template : published) {
      requireId(template.id());
      if (!ids.add(template.id())) throw invalid("模板编号重复：" + template.id());
      if (blank(template.name()) || blank(template.description()) || template.version() < 1)
        throw invalid("请填写模板名称、说明和正整数版本：" + template.id());
      validateDepartments(template);
    }
  }

  public List<Template> published() {
    return published;
  }

  private static void validateDepartments(Template template) {
    if (template.departments() == null || template.departments().isEmpty())
      throw invalid("模板至少需要一个部门：" + template.id());
    var departments = new HashMap<String, Department>();
    for (var department : template.departments()) {
      requireId(department.id());
      if (departments.putIfAbsent(department.id(), department) != null)
        throw invalid("部门编号重复：" + department.id());
      if (blank(department.displayName()) || blank(department.responsibilities())
          || department.responsibilities().length() > 2000)
        throw invalid("请填写部门名称及 2000 字以内的职责：" + department.id());
    }
    for (var department : template.departments()) {
      var visited = new HashSet<String>();
      for (var current = department; current != null; current = departments.get(current.parentOrganizationId())) {
        if (!visited.add(current.id())) throw invalid("部门上下级存在循环：" + department.id());
        if (current.parentOrganizationId() != null && !departments.containsKey(current.parentOrganizationId()))
          throw invalid("上级部门不在同一模板中：" + current.id());
      }
    }
  }

  private static void requireId(String id) {
    if (blank(id) || !id.matches("[a-z0-9][a-z0-9-]{0,63}"))
      throw invalid("编号须为 1 至 64 个小写字母、数字或连字符：" + id);
  }

  private static boolean blank(String value) {
    return value == null || value.isBlank();
  }

  private static IllegalArgumentException invalid(String message) {
    return new IllegalArgumentException("组织架构模板配置错误，" + message);
  }
}
