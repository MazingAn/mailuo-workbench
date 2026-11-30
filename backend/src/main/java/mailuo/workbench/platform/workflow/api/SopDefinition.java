package mailuo.workbench.platform.workflow.api;

import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

public record SopDefinition(String id, int version, String name, List<Step> steps) {
  private static final Pattern ID = Pattern.compile("[a-zA-Z0-9][a-zA-Z0-9._-]{0,63}");

  public enum Kind { UNIT, COMPONENT }

  public record Step(String unitId, int version, Kind kind) {
    public Step(String unitId, int version) { this(unitId, version, Kind.UNIT); }
    public Step {
      if (kind == null) kind = Kind.UNIT;
      if (unitId == null || !ID.matcher(unitId).matches() || version < 1) {
        throw new IllegalArgumentException("SOP 步骤需要工作单元标识和版本");
      }
    }
  }

  public SopDefinition {
    steps = validate(id, version, name, steps);
  }

  static List<Step> validate(String id, int version, String name, List<Step> steps) {
    if (id == null || !ID.matcher(id).matches() || version < 1 || name == null || name.isBlank() || name.length() > 120) {
      throw new IllegalArgumentException("SOP 需要标识、正整数版本和名称");
    }
    if (steps == null || steps.isEmpty() || steps.size() > 64 || steps.stream().anyMatch(Objects::isNull)) {
      throw new IllegalArgumentException("SOP 需要 1 至 64 个完整步骤");
    }
    return List.copyOf(steps);
  }
}
