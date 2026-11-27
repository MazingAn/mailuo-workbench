package mailuo.workbench.business.crm.api;

import java.time.LocalDate;
import java.time.Year;
import java.time.YearMonth;
import java.time.DateTimeException;
import java.util.List;

public final class CustomerCareer {
  private CustomerCareer() {}

  public record Page<T>(List<T> items, boolean hasMore) {
    public Page { items = List.copyOf(items); }
  }

  public record Appointment(String id, long version, String unitName, String department, String title,
                            boolean current, String startedOn, String endedOn, String managedScope,
                            String responsibilities, String businessScope) {
    public Appointment {
      validateKey(id, version);
      unitName = required(unitName, 200, "任职单位");
      department = text(department, 160, "部门");
      title = required(title, 160, "职务");
      startedOn = date(startedOn, "任职开始时间");
      endedOn = date(endedOn, "任职结束时间");
      if (current && endedOn != null) throw new IllegalArgumentException("现任职务请留空结束时间");
      if (startedOn != null && endedOn != null && firstDay(startedOn).isAfter(lastDay(endedOn)))
        throw new IllegalArgumentException("任职结束时间不能早于开始时间");
      managedScope = text(managedScope, 2000, "主管范围");
      responsibilities = text(responsibilities, 3000, "主要工作职责");
      businessScope = text(businessScope, 2000, "主要业务归口");
    }
  }

  private static void validateKey(String id, long version) {
    if (id == null || !id.matches("[a-zA-Z0-9_-]{1,128}") || version < 0)
      throw new IllegalArgumentException("经历编号或版本无效");
  }

  private static String required(String value, int max, String label) {
    var result = text(value, max, label);
    if (result == null) throw new IllegalArgumentException("请填写" + label);
    return result;
  }

  private static String text(String value, int max, String label) {
    if (value == null || value.isBlank()) return null;
    var trimmed = value.strip();
    if (trimmed.length() > max || trimmed.indexOf('\0') >= 0)
      throw new IllegalArgumentException(label + "不超过 " + max + " 字");
    return trimmed;
  }

  /** 保留已知的精度。年、月、完整日期都可以作为历史资料录入。 */
  static String date(String value, String label) {
    if (value == null || value.isBlank()) return null;
    var trimmed = value.strip();
    if (!trimmed.matches("[0-9]{4}(?:-[0-9]{2}(?:-[0-9]{2})?)?") || trimmed.startsWith("0000"))
      throw new IllegalArgumentException(label + "可填写年、年月或完整日期");
    try {
      firstDay(trimmed);
      return trimmed;
    } catch (DateTimeException invalid) {
      throw new IllegalArgumentException(label + "不是有效日期", invalid);
    }
  }

  private static LocalDate firstDay(String value) {
    return switch (value.length()) {
      case 4 -> Year.parse(value).atDay(1);
      case 7 -> YearMonth.parse(value).atDay(1);
      default -> LocalDate.parse(value);
    };
  }

  private static LocalDate lastDay(String value) {
    return switch (value.length()) {
      case 4 -> Year.parse(value).atMonth(12).atEndOfMonth();
      case 7 -> YearMonth.parse(value).atEndOfMonth();
      default -> LocalDate.parse(value);
    };
  }
}
