package mailuo.workbench.platform.directory.api;

/** 目录删除在工作站写锁内检查业务数据中的持续引用。 */
public interface DirectoryReferenceGuard {
  void checkPersonDeletion(String personId);

  void checkOrganizationDeletion(String organizationId);

  /** 删除岗位或将岗位移出原组织前，检查外部领域仍在使用的职责。 */
  default void checkPositionRelease(String positionId) {}
}
