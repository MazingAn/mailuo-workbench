package mailuo.workbench.business.projects.application;

import java.util.List;
import mailuo.workbench.business.projects.api.ProjectFile.Template;
import mailuo.workbench.business.projects.domain.ProjectRules;

public final class ProjectTemplates {
  private final List<Template> templates;
  public ProjectTemplates(List<Template> templates) {
    templates.forEach(ProjectRules::template);
    if (templates.stream().map(t -> t.id() + ":" + t.version()).distinct().count() != templates.size())
      throw new IllegalArgumentException("项目模板版本重复");
    this.templates = List.copyOf(templates);
  }
  public List<Template> list() { return templates; }
  public Template require(String id, int version) {
    return templates.stream().filter(t -> t.id().equals(id) && t.version() == version).findFirst()
        .orElseThrow(() -> new IllegalArgumentException("项目模板版本不存在"));
  }
}
