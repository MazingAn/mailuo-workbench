package mailuo.workbench.business.crm.application;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import mailuo.workbench.business.crm.api.CustomerFeedback.Category;
import mailuo.workbench.business.crm.api.CustomerFeedback.Choice;
import mailuo.workbench.business.crm.api.CustomerFeedback.Dimension;
import mailuo.workbench.business.crm.api.CustomerFeedback.Draft;

public final class CustomerFeedbackCatalog {
  private final List<Dimension> dimensions;
  private final Map<String, Dimension> byCode;

  public CustomerFeedbackCatalog(List<Dimension> dimensions) {
    this.dimensions = List.copyOf(dimensions);
    this.byCode = dimensions.stream().collect(Collectors.toUnmodifiableMap(Dimension::code, Function.identity()));
  }

  public List<Dimension> dimensions() {
    return dimensions;
  }

  public void validate(Draft draft) {
    validate(draft.category(), draft.selections(), draft.observation());
  }

  public void validate(Category category, Map<String, List<String>> selections, String observation) {
    for (var selection : selections.entrySet()) {
      var dimension = byCode.get(selection.getKey());
      if (dimension == null || dimension.category() != category)
        throw new IllegalArgumentException("所选评价维度不属于当前分类");
      if (selection.getValue().size() > dimension.maxChoices()
          || !dimension.options().stream().map(Choice::code).toList().containsAll(selection.getValue()))
        throw new IllegalArgumentException("「" + dimension.label() + "」的选项无效");
    }
    if (selections.getOrDefault("food_restrictions", List.of()).contains("other")
        && (observation == null || observation.isBlank()))
      throw new IllegalArgumentException("请在观察事实中补充具体饮食忌口");
  }
}
