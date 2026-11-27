package mailuo.workbench.bootstrap.wiring;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.json.JsonMapper;

class TemplateConfigurationTests {
  private final JsonMapper json = JsonMapper.builder().build();
  private final TemplateConfiguration configuration = new TemplateConfiguration();

  @Test
  void loadsPublishedOrganizationTemplatesFromThePackagedConfiguration() throws Exception {
    var catalog = configuration.organizationTemplates(
        json, new ClassPathResource("templates/organizations.json"));
    var published = catalog.published();
    assertEquals(List.of("micro", "functional", "trade", "services", "manufacturing", "technology"),
        published.stream().map(template -> template.id()).toList());
    assertEquals(37, published.stream().mapToInt(template -> template.departments().size()).sum());
    assertTrue(published.stream().allMatch(template -> template.version() == 2));
    assertTrue(published.stream().flatMap(template -> template.departments().stream())
        .map(department -> department.responsibilities())
        .allMatch(text -> text.startsWith("部门定位 ") && text.contains("\n主要职责 ") && text.contains("\n适合任务 ")));
    var factory = published.stream().filter(template -> template.id().equals("manufacturing"))
        .findFirst().orElseThrow();
    var warehouse = factory.departments().stream().filter(department -> department.id().equals("mfg-store"))
        .findFirst().orElseThrow();
    assertEquals("仓储组", warehouse.displayName());
    assertEquals("mfg-sup", warehouse.parentOrganizationId());
    assertFalse(warehouse.responsibilities().isBlank());
  }

  @Test
  void rejectsMissingParentsCyclesAndRepeatedDepartmentIdsBeforePublishing() {
    invalid("上级部门不在同一模板中", department("child", "missing"));
    invalid("部门上下级存在循环", department("first", "second") + "," + department("second", "first"));
    invalid("部门编号重复", department("first", null) + "," + department("first", null));
  }

  private void invalid(String reason, String departments) {
    var input = """
        [{"id":"example","name":"测试模板","description":"配置校验","version":2,"departments":[%s]}]
        """.formatted(departments);
    var source = new ByteArrayResource(input.getBytes(StandardCharsets.UTF_8), "broken template");
    var error = assertThrows(IllegalStateException.class, () -> configuration.organizationTemplates(json, source));
    assertTrue(error.getMessage().contains("broken template"));
    assertTrue(assertInstanceOf(IllegalArgumentException.class, error.getCause()).getMessage().contains(reason));
  }

  private static String department(String id, String parent) {
    return """
        {"id":"%s","displayName":"测试部门","parentOrganizationId":%s,"responsibilities":"办理测试"}
        """.formatted(id, parent == null ? "null" : "\"" + parent + "\"");
  }
}
