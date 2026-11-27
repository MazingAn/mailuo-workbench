package mailuo.workbench.platform.directory.application;

import mailuo.workbench.platform.directory.port.out.DirectoryAdminStore;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.ResourceAccess;

/** 人工档案按归属部门授权，任职按它自己的部门授权。创建/调动须同时拥有原范围和目标范围。 */
public final class DirectoryAccess {
  private final DirectoryAdminStore store;
  private final ResourceAccess access;

  public DirectoryAccess(DirectoryAdminStore store, ResourceAccess access) {
    this.store = store;
    this.access = access;
  }

  public boolean visible(Actor actor, String org, String personId) {
    return access.permits(actor, "directory.read", org, personId)
        || access.permits(actor, "directory.manage", org, personId);
  }

  public String home(String id) {
    return store
        .findEmployeeProfile(id)
        .orElseThrow(() -> new IllegalArgumentException("员工不存在"))
        .homeOrganizationId();
  }

  public void person(Actor actor, String action, String id) {
    String organization = home(id);
    if (action.equals("directory.read") && visible(actor, organization, id)) return;
    access.require(actor, action, organization, id);
  }

  public void organization(Actor actor, String action, String id) {
    access.require(actor, action, id, null);
  }

  public void position(Actor actor, String action, String id) {
    var pos = store.findPosition(id).orElseThrow(() -> new IllegalArgumentException("岗位不存在"));
    organization(actor, action, pos.organizationId());
  }

  public void appointment(Actor actor, String personId, String positionId) {
    // 分配岗位须同时有权管理该员工档案和目标岗位。
    person(actor, "directory.manage", personId);
    position(actor, "directory.manage", positionId);
  }
}
