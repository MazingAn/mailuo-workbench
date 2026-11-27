package mailuo.workbench.ai.modelgateway.adapter.out.sql;

import mailuo.workbench.platform.directory.api.DirectoryReferenceGuard;
import mailuo.workbench.platform.persistence.api.RelationalDatabase;

/** 模型使用记录的引用检查只访问模型域自己的表。 */
public record ModelPersonReferences(RelationalDatabase db) implements DirectoryReferenceGuard {
  @Override public void checkOrganizationDeletion(String id) {}
  @Override public void checkPersonDeletion(String id) {
    boolean referenced = db.transaction(connection -> {
      try (var query = connection.prepareStatement("select exists(select 1 from model_allowances where person_id=? union all select 1 from model_calls where person_id=?)")) {
        query.setString(1, id); query.setString(2, id);
        try (var result = query.executeQuery()) { result.next(); return result.getBoolean(1); }
      }
    });
    if (referenced) throw new IllegalStateException("员工有模型使用引用，请保留人员档案并调整人员状态");
  }
}
