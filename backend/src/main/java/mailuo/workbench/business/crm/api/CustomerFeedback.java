package mailuo.workbench.business.crm.api;

import com.fasterxml.jackson.annotation.JsonFormat;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

public final class CustomerFeedback {
  private CustomerFeedback() {}

  public enum Category { WORK, PERSONAL, HOSPITALITY }

  public enum Source { FIRSTHAND, CUSTOMER_STATED, REPORTED }

  public record Choice(String code, String label) {
    public Choice {
      if (!validCode(code) || label == null || label.isBlank())
        throw new IllegalArgumentException("客户评价选项设置无效");
    }
  }

  public record Dimension(Category category, String code, String label, String prompt, int maxChoices,
                          List<Choice> options) {
    public Dimension {
      if (category == null || !validCode(code) || label == null || label.isBlank() || prompt == null || prompt.isBlank()
          || options == null || maxChoices < 1 || maxChoices > options.size()
          || options.stream().map(Choice::code).distinct().count() != options.size())
        throw new IllegalArgumentException("客户评价维度设置无效");
      options = List.copyOf(options);
    }
  }

  public record Draft(String id, long version, Category category, Source source, String observedOn,
                      String observation, String guidance, Map<String, List<String>> selections) {
    public Draft {
      if (id == null || !id.matches("[a-zA-Z0-9_-]{1,128}") || version < 0)
        throw new IllegalArgumentException("评价编号或版本无效");
      if (category == null) throw new IllegalArgumentException("请选择评价分类");
      if (source == null) throw new IllegalArgumentException("请选择记录来源");
      observedOn = CustomerCareer.date(observedOn, "观察日期");
      observation = Objects.requireNonNullElse(text(observation, 2000, "观察事实"), "");
      guidance = text(guidance, 1200, "沟通或接待建议");
      selections = normalizeChoices(selections);
      if (observation.isEmpty() && selections.isEmpty())
        throw new IllegalArgumentException("请选择至少一项，或填写观察事实");
    }
  }

  public record Entry(String id, long version, Category category, Source source, String observedOn,
                      String observation, String guidance, Map<String, List<String>> selections,
                      String authorId, String authorName,
                      @JsonFormat(shape = JsonFormat.Shape.STRING) Instant createdAt,
                      @JsonFormat(shape = JsonFormat.Shape.STRING) Instant updatedAt) {
    public boolean matches(Draft draft) {
      return category == draft.category() && source == draft.source()
          && Objects.equals(observedOn, draft.observedOn())
          && Objects.equals(observation, draft.observation()) && Objects.equals(guidance, draft.guidance())
          && selections.equals(draft.selections());
    }
  }

  public record Page(List<Entry> items, boolean hasMore) {
    public Page { items = List.copyOf(items); }
  }

  public record Editor(String customerName, List<Dimension> dimensions, Entry entry) {}

  public static final class Missing extends RuntimeException {}

  static Map<String, List<String>> normalizeChoices(Map<String, List<String>> input) {
    if (input == null || input.isEmpty()) return Map.of();
    var selections = new TreeMap<String, List<String>>();
    for (var choice : input.entrySet()) {
      var values = choice.getValue();
      if (!validCode(choice.getKey()) || values == null || values.isEmpty()
          || values.stream().anyMatch(code -> !validCode(code)) || values.stream().distinct().count() != values.size())
        throw new IllegalArgumentException("评价维度选项格式无效");
      selections.put(choice.getKey(), values.stream().sorted().toList());
    }
    return Collections.unmodifiableMap(selections);
  }

  private static boolean validCode(String code) {
    return code != null && code.matches("[a-z][a-z0-9_]{0,63}");
  }

  static String text(String input, int max, String label) {
    if (input == null || input.isBlank()) return null;
    var value = input.strip();
    if (value.length() > max || value.chars().anyMatch(c -> Character.isISOControl(c) && c != '\n' && c != '\r' && c != '\t'))
      throw new IllegalArgumentException(label + "最多 " + max + " 字，请使用普通文本");
    return value;
  }
}
