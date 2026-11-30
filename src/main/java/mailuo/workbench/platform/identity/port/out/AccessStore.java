package mailuo.workbench.platform.identity.port.out;

import java.util.List;
import java.util.UUID;
import mailuo.workbench.platform.identity.api.AccessGrant;
import mailuo.workbench.platform.identity.api.AccessRole;

public interface AccessStore {
  List<AccessRole> roles();

  List<AccessGrant> grants(String personId);

  void saveRole(AccessRole role);

  UUID grant(AccessGrant grant, UUID requestId);

  void revoke(UUID id);
}
