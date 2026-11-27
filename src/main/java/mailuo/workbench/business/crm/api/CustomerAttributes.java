package mailuo.workbench.business.crm.api;

import com.fasterxml.jackson.annotation.JsonFormat;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import mailuo.workbench.business.crm.api.CustomerFeedback.Category;
import mailuo.workbench.business.crm.api.CustomerFeedback.Dimension;
import mailuo.workbench.business.crm.api.CustomerFeedback.Source;

public final class CustomerAttributes {
  private CustomerAttributes() {}

  public record Section(Map<String, List<String>> selections, Source source,
                        String observedOn, String observation, String guidance) {
    public Section {
      selections = CustomerFeedback.normalizeChoices(selections);
      observedOn = CustomerCareer.date(observedOn, "确认日期");
      observation = CustomerFeedback.text(observation, 2000, "依据与补充");
      guidance = CustomerFeedback.text(guidance, 1200, "沟通或接待建议");
      if (source == null || selections.isEmpty() && observation == null && guidance == null)
        throw new IllegalArgumentException("请填写客户属性，并选择信息来源");
    }
  }

  public record Draft(long version, Map<Category, Section> sections) {
    public Draft {
      if (version < 0 || sections == null || sections.entrySet().stream().anyMatch(
          section -> section.getKey() == null || section.getValue() == null))
        throw new IllegalArgumentException("客户属性格式或版本无效");
      sections = Map.copyOf(sections);
    }
  }

  public record Profile(String personId, long version, Map<Category, Section> sections,
                        String updatedById, String updatedByName,
                        @JsonFormat(shape = JsonFormat.Shape.STRING) Instant updatedAt) {
    public Profile { sections = Map.copyOf(sections); }
  }

  public record View(Profile profile, List<Dimension> dimensions) {}
}
