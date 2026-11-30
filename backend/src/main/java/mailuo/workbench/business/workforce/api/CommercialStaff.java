package mailuo.workbench.business.workforce.api;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import mailuo.workbench.platform.directory.api.Classification;
import mailuo.workbench.business.crm.api.CustomerCard.Type;

public interface CommercialStaff {
  enum Capability { CUSTOMER_MAINTAINER, CUSTOMER_PERSON_MAINTAINER, CUSTOMER_COMPANY_MAINTAINER, MARKETING }

  record Binding(String positionId, String organizationId, Set<Capability> capabilities, long version) {
    public Binding {
      if (capabilities == null) throw new IllegalArgumentException("请提交岗位职责，撤销时提交空数组");
      if (capabilities.stream().anyMatch(Objects::isNull)) throw new IllegalArgumentException("岗位职责不能为空值");
      capabilities = Set.copyOf(capabilities);
    }
  }

  record PositionView(String positionId, String positionName, String organizationId,
                      String organizationName, long version, Set<Capability> capabilities) {}
  record Option(String id, String name) {}
  record CustomerScope(List<Option> readable, List<Option> managed, List<Option> importable,
                       List<Option> feedbackReadable, List<Option> feedbackWritable,
                       List<Option> attributesReadable, List<Option> attributesWritable) {}
  record Context(List<Option> managedOrganizations, List<Option> readableOrganizations,
                 List<Option> classifications, boolean canConfigure, boolean marketingProfile,
                 List<String> marketPositionIds, Map<Type, CustomerScope> customerScopes,
                 List<Classification> unitNatures, boolean canManageUnitNatures) {}
  record MarketingProfile(String personId, long version, String region, String industry, String channel) {
    public MarketingProfile {
      region = text(region);
      industry = text(industry);
      channel = text(channel);
    }
    private static String text(String input) {
      var value = input == null ? "" : input.strip();
      if (value.length() > 200 || value.chars().anyMatch(Character::isISOControl))
        throw new IllegalArgumentException("区域、行业和渠道各限 200 字且不能含控制字符");
      return value;
    }
  }
}
