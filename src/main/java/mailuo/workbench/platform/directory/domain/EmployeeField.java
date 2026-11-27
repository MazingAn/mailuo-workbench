package mailuo.workbench.platform.directory.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashSet;
import java.util.List;

/** 公司自行配置的人工档案字段。稳定编码用于保存值，名称可独立修改。 */
public record EmployeeField(
    String key, String label, Kind kind, List<String> options, boolean enabled, long version) {
  public enum Kind {
    TEXT,
    NUMBER,
    DATE,
    BOOLEAN,
    CHOICE
  }

  public EmployeeField {
    if (key == null || !key.matches("[a-zA-Z][a-zA-Z0-9_]{0,63}"))
      throw new IllegalArgumentException("字段编码须为字母开头的字母、数字或下划线");
    label = label == null ? "" : label.strip();
    if (label.isEmpty() || label.length() > 80 || kind == null || version < 0)
      throw new IllegalArgumentException("请检查字段名称、类型和版本");
    var choices = new LinkedHashSet<String>();
    if (options != null)
      for (var item : options) {
        if (item == null || item.isBlank() || item.length() > 100)
          throw new IllegalArgumentException("选项须为 1 至 100 字");
        choices.add(item.strip());
      }
    if (choices.size() > 100 || (kind == Kind.CHOICE) != !choices.isEmpty())
      throw new IllegalArgumentException("单选字段须有 1 至 100 个选项，其他类型请留空");
    options = List.copyOf(choices);
  }

  public String normalize(String value) {
    if (value == null || value.isBlank()) return null;
    String text = value.strip();
    if (text.length() > 2000) throw invalid();
    return switch (kind) {
      case TEXT -> text;
      case NUMBER -> {
        if (text.length() > 64 || !text.matches("[+-]?[0-9]+(\\.[0-9]+)?")) throw invalid();
        yield new BigDecimal(text).stripTrailingZeros().toPlainString();
      }
      case DATE -> {
        try {
          if (!text.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}") || LocalDate.parse(text).getYear() < 1)
            throw invalid();
        } catch (DateTimeParseException ex) {
          throw invalid();
        }
        yield text;
      }
      case BOOLEAN -> {
        if (!text.equals("true") && !text.equals("false")) throw invalid();
        yield text;
      }
      case CHOICE -> {
        if (!options.contains(text)) throw invalid();
        yield text;
      }
    };
  }

  private IllegalArgumentException invalid() {
    return new IllegalArgumentException("请核对“" + label + "”的值");
  }
}
