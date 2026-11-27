package mailuo.workbench.business.projects.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import mailuo.workbench.business.projects.api.ProjectFile.*;

public final class ProjectRules {
  private ProjectRules() {}

  public static String text(String value, int limit) {
    if (value == null || value.isBlank() || value.length() > limit || value.indexOf('\0') >= 0)
      throw new IllegalArgumentException("请核对项目必填内容与长度");
    return value.strip();
  }

  public static void template(Template template) {
    text(template.id(), 80); text(template.name(), 120);
    if (template.version() < 1 || template.fields().size() > 100 || template.knowledgeSections().isEmpty())
      throw new IllegalArgumentException("项目模板版本、字段或知识目录无效");
    fields(template.fields());
    var sections = new HashSet<String>();
    for (var section : template.knowledgeSections()) {
      if (!sections.add(text(section.code(), 80))) throw new IllegalArgumentException("知识目录编码重复");
      text(section.name(), 120);
    }
  }

  public static List<Field> fields(Input input, Template template) {
    if (input.customFields().size() > 50) throw new IllegalArgumentException("自定义字段最多 50 项");
    var all = new ArrayList<>(template.fields());
    all.addAll(input.customFields());
    fields(all);
    return List.copyOf(all);
  }

  private static void fields(List<Field> fields) {
    var codes = new HashSet<String>();
    for (var field : fields) {
      if (field.code() == null || !field.code().matches("[a-z][a-zA-Z0-9_]{0,63}")
          || !codes.add(field.code()) || field.kind() == null)
        throw new IllegalArgumentException("项目字段编码须唯一且有效");
      text(field.label(), 120); text(field.group(), 80);
      if (field.guidance() != null && field.guidance().length() > 2000)
        throw new IllegalArgumentException("项目字段引导内容过长");
      if (field.options().size() > 100 || field.options().stream().distinct().count() != field.options().size()
          || field.kind() == Kind.SELECT && field.options().isEmpty())
        throw new IllegalArgumentException("请选择有效的字段选项");
      field.options().forEach(option -> text(option, 200));
    }
  }

  public static List<String> validate(Input input, Template template) {
    text(input.name(), 200); text(input.organizationId(), 128); text(input.ownerId(), 128);
    if (input.version() < 0 || input.status() == null || !template.id().equals(input.templateId())
        || template.version() != input.templateVersion()) throw new IllegalArgumentException("项目版本或模板无效");
    if (input.customerId() != null) text(input.customerId(), 128);
    var fields = fields(input, template);
    var codes = fields.stream().map(Field::code).collect(java.util.stream.Collectors.toSet());
    if (!codes.containsAll(input.values().keySet()) || !codes.containsAll(input.required().keySet()))
      throw new IllegalArgumentException("请先定义字段，再填写内容和必填设置");
    var missing = new ArrayList<String>();
    for (var field : fields) {
      var value = input.values().get(field.code());
      if (value == null || value.isBlank()) {
        if (input.required().getOrDefault(field.code(), field.required())) missing.add(field.code());
        continue;
      }
      text(value, field.kind() == Kind.TEXTAREA ? 12000 : 1000);
      try {
        switch (field.kind()) {
          case DATE -> {
            if (!value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}") || value.startsWith("0000"))
              throw new IllegalArgumentException();
            LocalDate.parse(value);
          }
          case DECIMAL -> {
            if (!value.matches("[0-9]{1,24}(\\.[0-9]{1,6})?") || new BigDecimal(value).precision() > 24)
              throw new IllegalArgumentException();
          }
          case SELECT -> { if (!field.options().contains(value)) throw new IllegalArgumentException(); }
          default -> {}
        }
      } catch (RuntimeException invalid) {
        throw new IllegalArgumentException("项目字段格式不正确：" + field.label());
      }
    }
    String start = input.values().get("startOn"), end = input.values().get("endOn");
    if (start != null && !start.isBlank() && end != null && !end.isBlank() && start.compareTo(end) > 0)
      throw new IllegalArgumentException("项目计划结束日期须在开始日期之后");
    if (input.status() == Status.ACTIVE && !missing.isEmpty())
      throw new IllegalArgumentException("项目启用前请补齐必填字段：" + String.join("、", missing));
    return List.copyOf(missing);
  }
}
