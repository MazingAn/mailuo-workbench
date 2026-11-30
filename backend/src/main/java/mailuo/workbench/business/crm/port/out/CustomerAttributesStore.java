package mailuo.workbench.business.crm.port.out;

import java.util.Optional;
import mailuo.workbench.business.crm.api.CustomerAttributes.Profile;

public interface CustomerAttributesStore {
  Optional<Profile> find(String personId);

  boolean save(Profile profile, long previousVersion);
}
