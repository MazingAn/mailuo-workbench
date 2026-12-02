package mailuo.workbench.business.projects;

import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import mailuo.workbench.business.projects.api.ProjectFile.*;
import mailuo.workbench.business.projects.application.ProjectTemplates;
import mailuo.workbench.business.projects.domain.ProjectPhaseGuidance;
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
  @Test void templatesHaveUsableGuidanceAndIndependentKnowledgeLayouts() throws Exception {
    var templates = catalog().list();
    var goals = new HashSet<String>();
    var examples = new HashSet<String>();
    assertEquals(11, templates.size());
    assertEquals(11, templates.stream().map(Template::id).distinct().count());
    assertEquals(List.of("项目启动与对齐", "方案设计与评审", "系统开发与联调", "试运行与优化", "交付验收", "项目收尾与归档"), catalog().require("platform-delivery", 1).phases());
    for (var template : templates) {
      assertFalse(template.phases().isEmpty());
      assertTrue(template.knowledgeSections().size() >= 6);
      assertTrue(template.fields().stream().allMatch(f -> f.guidance() != null && !f.guidance().isBlank()));
      var unknownVersion = new Template(template.id(), 99, template.name(), template.description(),
          template.fields(), template.phases(), template.knowledgeSections());
      for (int index = 0; index < template.phases().size(); index++) {
        var guide = ProjectPhaseGuidance.details(template, index);
        String phase = template.name() + " / " + template.phases().get(index);
        assertTrue(goals.add(guide.goal()), phase);
        assertTrue(examples.add(guide.example()), phase);
        assertTrue(guide.actions().size() >= 2 && guide.actions().stream().noneMatch(String::isBlank), phase);
        assertNotEquals(ProjectPhaseGuidance.details(unknownVersion, index), guide, phase);
        assertTrue(List.of(guide.goal(), guide.contact(), guide.evidence(), guide.example(), guide.completion())
            .stream().noneMatch(String::isBlank), phase);
        var summary = ProjectPhaseGuidance.forPhase(template, index);
        assertTrue(summary.contains("项目知识库") && summary.length() <= 2000, phase);
      }
    }
    assertNotEquals(catalog().require("software-development", 1).knowledgeSections(),
        catalog().require("construction", 1).knowledgeSections());
  }
  @Test void fixedSnapshotsMatchPhaseNameAndNeverBorrowAnotherVersionsInstructions() throws Exception {
    var software = catalog().require("software-development", 1);
    var reordered = new Template(software.id(), 1, software.name(), null, software.fields(),
        List.of("测试验收", "定制阶段"), software.knowledgeSections());
    assertEquals(ProjectPhaseGuidance.details(software, 3), ProjectPhaseGuidance.details(reordered, 0));
    assertTrue(ProjectPhaseGuidance.details(reordered, 1).goal().contains("定制阶段"));

    var newVersion = new Template(software.id(), 2, software.name(), null, software.fields(),
        software.phases(), software.knowledgeSections());
    assertNotEquals(ProjectPhaseGuidance.details(software, 0), ProjectPhaseGuidance.details(newVersion, 0));
    assertTrue(ProjectPhaseGuidance.details(newVersion, 0).goal().contains("需求调研"));
  }
  @Test void everyStandardStagePointsToExistingEvidenceSectionsForItsOwnTemplate() throws Exception {
    var templates = catalog();
    for (var template : templates.list()) {
      var available = template.knowledgeSections().stream().map(Section::code).toList();
      for (int index = 0; index < template.phases().size(); index++) {
        var sections = ProjectPhaseGuidance.sourceSections(template, index);
        var phase = template.name() + " / " + template.phases().get(index);
        assertTrue(sections.size() >= 2 && sections.size() <= 3, phase);
        assertTrue(available.containsAll(sections), phase);
        assertEquals(sections.size(), new HashSet<>(sections).size(), phase);
        assertFalse(sections.contains("contracts"), phase);
      }
    }
    assertEquals(List.of("siteRecords", "design", "overview"),
        ProjectPhaseGuidance.sourceSections(templates.require("construction", 1), 0));
    assertEquals(List.of("research", "communications", "overview"),
        ProjectPhaseGuidance.sourceSections(templates.require("professional-service", 1), 0));
  }

  @Test void missingSnapshotSectionsAndNonstandardStagesYieldOnlyKnownEvidenceLocations() throws Exception {
    var original = catalog().require("construction", 1);
    var partial = new Template(original.id(), 1, original.name(), null, original.fields(),
        List.of("移交", "前期准备", "自定义核对"), List.of(new Section("design", "图纸存档", null)));
    assertEquals(List.of("design"), ProjectPhaseGuidance.sourceSections(partial, 0));
    assertEquals(List.of("design"), ProjectPhaseGuidance.sourceSections(partial, 1));
    assertTrue(ProjectPhaseGuidance.sourceSections(partial, 2).isEmpty());
    assertTrue(ProjectPhaseGuidance.sourceSections(partial, -1).isEmpty());
    assertTrue(ProjectPhaseGuidance.sourceSections(partial, 3).isEmpty());
    var otherVersion = new Template(original.id(), 2, original.name(), null, original.fields(),
        original.phases(), original.knowledgeSections());
    assertTrue(ProjectPhaseGuidance.sourceSections(otherVersion, 0).isEmpty());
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
