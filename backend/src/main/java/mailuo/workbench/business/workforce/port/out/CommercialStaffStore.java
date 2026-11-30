package mailuo.workbench.business.workforce.port.out;

import java.util.Collection;
import java.util.Map;
import mailuo.workbench.business.workforce.api.CommercialStaff.Binding;
import mailuo.workbench.business.workforce.api.CommercialStaff.MarketingProfile;

public interface CommercialStaffStore {
  Map<String, Binding> bindings(Collection<String> positions);
  void save(Binding binding);
  MarketingProfile profile(String personId);
  void save(MarketingProfile profile);
}
