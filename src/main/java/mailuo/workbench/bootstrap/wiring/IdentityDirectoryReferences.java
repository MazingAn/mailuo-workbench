package mailuo.workbench.bootstrap.wiring;

import mailuo.workbench.platform.directory.api.DirectoryReferenceGuard;
import mailuo.workbench.platform.identity.api.IdentityReferences;

public record IdentityDirectoryReferences(IdentityReferences source) implements DirectoryReferenceGuard {
  @Override public void checkPersonDeletion(String id) { source.checkPersonDeletion(id); }
  @Override public void checkOrganizationDeletion(String id) { source.checkOrganizationDeletion(id); }
}
