package mailuo.workbench.business.projects;

import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import mailuo.workbench.business.projects.api.ProjectFile.*;
import mailuo.workbench.business.projects.application.ProjectTemplates;
import mailuo.workbench.business.projects.domain.ProjectRules;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ProjectTemplateTests {
  private ProjectTemplates catalog() throws Exception {
    try (var stream = getClass().getResourceAsStream("/projects/templates-v1.json")) {
      return new ProjectTemplates(List.of(JsonMapper.builder().build().readValue(stream, Template[].class)));
    }
  }
  private Input input(Status status, Map<String, String> values, Map<String, Boolean> required, List<Field> extra) {
    return new Input(0, "试用项目", "sales", "alice", null, "general", 1, status, values, required, extra);
  }
  @Test void tenTemplatesHaveUsableGuidanceAndIndependentKnowledgeLayouts() throws Exception {
    var templates = catalog().list();
    assertEquals(10, templates.size());
    assertEquals(10, templates.stream().map(Template::id).distinct().count());
    for (var template : templates) {
      assertFalse(template.phases().isEmpty());
      assertTrue(template.knowledgeSections().size() >= 6);
      assertTrue(template.fields().stream().allMatch(f -> f.guidance() != null && !f.guidance().isBlank()));
      var phaseGuidance=java.util.stream.IntStream.range(0,template.phases().size()).mapToObj(index->mailuo.workbench.business.projects.domain.ProjectPhaseGuidance.forPhase(template,index)).toList();
      assertEquals(template.phases().size(),new HashSet<>(phaseGuidance).size());
      assertTrue(phaseGuidance.stream().allMatch(text->text.contains("项目知识库")));
    }
    assertNotEquals(catalog().require("software-development", 1).knowledgeSections(),
        catalog().require("construction", 1).knowledgeSections());
  }
  @Test void draftsKeepMissingFieldsAndOperatorsCanChangeRequirementsAndAddFields() throws Exception {
    var template = catalog().require("general", 1);
    assertTrue(ProjectRules.validate(input(Status.DRAFT, Map.of(), Map.of(), List.of()), template).contains("objective"));
    assertThrows(IllegalArgumentException.class,
        () -> ProjectRules.validate(input(Status.ACTIVE, Map.of(), Map.of(), List.of()), template));
    var requirements = Map.of("objective", false, "scope", false, "acceptance", false, "deliverables", false);
    assertTrue(ProjectRules.validate(input(Status.ACTIVE, Map.of(), requirements, List.of()), template).isEmpty());
    var extra = new Field("testDate", "试用日期", "补充资料", Kind.DATE, true, null, List.of());
    assertThrows(IllegalArgumentException.class, () -> ProjectRules.validate(
        input(Status.ACTIVE, Map.of("testDate", "2026-02-30"), requirements, List.of(extra)), template));
    assertTrue(ProjectRules.validate(input(Status.ACTIVE, Map.of("testDate", "2026-02-28"),
        requirements, List.of(extra)), template).isEmpty());
    assertThrows(IllegalArgumentException.class, () -> ProjectRules.validate(
        input(Status.DRAFT, Map.of(), requirements, List.of(template.fields().getFirst())), template));
  }
}
