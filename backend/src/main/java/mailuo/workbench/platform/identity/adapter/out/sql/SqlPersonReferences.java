package mailuo.workbench.platform.identity.adapter.out.sql;

import mailuo.workbench.platform.identity.api.IdentityReferences;
import mailuo.workbench.platform.persistence.api.RelationalDatabase;

/** 跨库引用存在时保留人员档案，账号仍可独立停用或删除。 */
public final class SqlPersonReferences implements IdentityReferences {
  private final RelationalDatabase db;

  public SqlPersonReferences(RelationalDatabase db) {
    this.db = db;
  }

  public void checkPersonDeletion(String id) {
    boolean referenced =
        db.transaction(
            c -> {
              try (var q =
                  c.prepareStatement(
                      "select exists(select 1 from auth_grants where person_id=?)")) {
                q.setString(1, id);
                try (var rs = q.executeQuery()) {
                  rs.next();
                  return rs.getBoolean(1);
                }
              }
            });
    if (referenced) throw new IllegalStateException("员工有授权或模型使用引用，请保留人员档案并调整人员状态");
  }

  public void checkOrganizationDeletion(String id) {
    boolean referenced =
        db.transaction(
            c -> {
              try (var q =
                  c.prepareStatement(
                      "select exists(select 1 from auth_grants where ?=any(organization_ids))")) {
                q.setString(1, id);
                try (var rs = q.executeQuery()) {
                  rs.next();
                  return rs.getBoolean(1);
                }
              }
            });
    if (referenced) throw new IllegalStateException("部门仍被授权范围引用，请先撤销或重配授权");
  }
}
