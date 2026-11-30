package mailuo.workbench.platform.identity.application;

import static org.junit.jupiter.api.Assertions.*;
import java.time.Clock;
import java.util.List;
import java.util.Set;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.AccessDenied;
import mailuo.workbench.platform.identity.api.PermissionModule;
import org.junit.jupiter.api.Test;

class PermissionCatalogTests {
  private static PermissionModule module() {
    return new PermissionModule("contracts", "合同", List.of(new PermissionModule.Permission("contracts.manage", "维护合同")));
  }
  @Test void evenAdminCannotExecuteAnUndeclaredAction() {
    var catalog = new PermissionCatalog(List.of(module()));
    var access = new AccessControl(null, null, Clock.systemUTC(), catalog);
    var admin = new Actor("admin", true);
    assertTrue(access.permits(admin, "contracts.manage", null, null));
    assertFalse(access.permits(admin, "contracts.delete.unimplemented", null, null));
    assertThrows(AccessDenied.class, () -> access.require(admin, "contracts.delete.unimplemented", null, null));
  }
  @Test void unknownGrantsAreFilteredAndDuplicateModulesFailAtStartup() {
    var catalog = new PermissionCatalog(List.of(module()));
    assertEquals(Set.of("contracts.manage"), catalog.registered(Set.of("contracts.manage", "imaginary.write")));
    assertThrows(IllegalStateException.class, () -> new PermissionCatalog(List.of(module(), module())));
    assertThrows(IllegalArgumentException.class, () -> new PermissionModule.Permission("", "未实现"));
  }
}
