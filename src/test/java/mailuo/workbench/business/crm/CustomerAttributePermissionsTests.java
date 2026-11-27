package mailuo.workbench.business.crm;

import static mailuo.workbench.business.crm.api.CustomerPermissions.ATTRIBUTES_READ;
import static mailuo.workbench.business.crm.api.CustomerPermissions.ATTRIBUTES_WRITE;
import static mailuo.workbench.business.crm.api.CustomerPermissions.canMaintainAttributes;
import static mailuo.workbench.business.crm.api.CustomerPermissions.canReadAttributes;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.util.List;
import java.util.Set;
import mailuo.workbench.business.crm.api.CustomerPermissions;
import mailuo.workbench.business.crm.api.CustomerCard.Type;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.application.AccessControl;
import mailuo.workbench.platform.identity.api.AccessGrant.Scope;
import org.junit.jupiter.api.Test;

class CustomerAttributePermissionsTests {
  private final AccessControl access = new AccessControl(null, null, Clock.systemUTC(),
      new mailuo.workbench.platform.identity.application.PermissionCatalog(java.util.List.of(CustomerPermissions.module())));

  @Test
  void scopedCustomerMaintenanceIncludesAttributesWithoutADuplicateGrant() {
    var salesEmployee = new Actor("sales", false, Set.of(), List.of());
    assertTrue(canReadAttributes(access, salesEmployee, "sales", true));
    assertTrue(canMaintainAttributes(access, salesEmployee, "sales", true));
    assertFalse(canReadAttributes(access, salesEmployee, "other", false));
    assertFalse(canMaintainAttributes(access, salesEmployee, "other", false));
  }

  @Test
  void attributeReadGrantStaysReadOnlyAndWithinDepartment() {
    var reader = granted(ATTRIBUTES_READ);
    assertTrue(canReadAttributes(access, reader, "sales", false));
    assertFalse(canMaintainAttributes(access, reader, "sales", false));
    assertFalse(canReadAttributes(access, reader, "other", false));
  }

  @Test
  void independentAttributeMaintenanceGrantAlsoAllowsRead() {
    var maintainer = granted(ATTRIBUTES_WRITE);
    assertTrue(canReadAttributes(access, maintainer, "sales", false));
    assertTrue(canMaintainAttributes(access, maintainer, "sales", false));
    assertFalse(canMaintainAttributes(access, maintainer, "other", false));
  }

  @Test
  void customerCardReadGrantAloneDoesNotUnlockAttributeData() {
    var reader = granted(CustomerPermissions.read(Type.PERSON));
    assertFalse(canReadAttributes(access, reader, "sales", false));
    assertFalse(canMaintainAttributes(access, reader, "sales", false));
  }

  private static Actor granted(String permission) {
    return new Actor("employee", false, Set.of(permission),
        List.of(new Actor.Authority(Set.of(permission), Scope.DEPARTMENT, Set.of("sales"))));
  }
}
