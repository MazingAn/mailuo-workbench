package mailuo.workbench.business.crm.api;

import java.util.Set;
import mailuo.workbench.business.crm.api.CustomerCard.Type;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.AccessDenied;

/** 客户读范围可独立授予；业务维护资格来自当前任职。 */
public interface CrmPositionAccess {
  Set<String> readableOrganizations(Actor actor);
  boolean canRead(Actor actor, String organizationId);
  boolean canMaintain(Actor actor, String organizationId);
  void requireMaintain(Actor actor, String organizationId);

  default Set<String> readableOrganizations(Actor actor, Type type) { return readableOrganizations(actor); }
  default boolean canRead(Actor actor, String organizationId, Type type) { return canRead(actor, organizationId); }
  default boolean canMaintain(Actor actor, String organizationId, Type type) { return canMaintain(actor, organizationId); }
  default void requireMaintain(Actor actor, String organizationId, Type type) {
    if (!canMaintain(actor, organizationId, type)) throw new AccessDenied();
  }
  default boolean canImport(Actor actor, String organizationId, Type type) { return false; }
}
