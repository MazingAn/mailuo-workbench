package mailuo.workbench.platform.directory.application;

import mailuo.workbench.platform.directory.api.Classification;
import java.util.*;
import java.util.function.Predicate;
import mailuo.workbench.platform.directory.domain.*;
import mailuo.workbench.platform.directory.port.out.ReferenceStore;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.ResourceAccess;
import mailuo.workbench.platform.identity.api.AccessDenied;

/** 公司的客户分类，供客户档案和旧管理界面共用。 */
public final class ReferenceData {
  private final ReferenceStore store;
  private final ResourceAccess access;
  private final Predicate<Actor> canReadCustomers;

  public ReferenceData(ReferenceStore store, ResourceAccess access, Predicate<Actor> canReadCustomers) {
    this.store = store;
    this.access = access;
    this.canReadCustomers = canReadCustomers;
  }

  public List<Classification> classifications(Actor actor) {
    if (!actor.permissions().stream()
        .anyMatch(
            p ->
                Set.of("directory.read", "directory.manage", "customers.read", "customers.manage")
                    .contains(p)) && !canReadCustomers.test(actor)) throw new AccessDenied();
    return store.classifications();
  }

  public void saveClassification(Actor actor, Classification classification) {
    access.require(actor, "directory.manage", null, null);
    if (classification.kind() == Classification.Kind.CUSTOMER_UNIT_NATURE
        && store.classifications().stream().anyMatch(existing -> existing.kind() == classification.kind()
            && !existing.id().equals(classification.id()) && existing.name().equalsIgnoreCase(classification.name())))
      throw new IllegalArgumentException("该单位性质名称已使用");
    store.saveClassification(classification);
  }
}
