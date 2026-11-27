package mailuo.workbench.platform.identity.api;

/** 身份数据引用保护，目录删除的接线由 bootstrap 负责。 */
public interface IdentityReferences {
  void checkPersonDeletion(String id);
  void checkOrganizationDeletion(String id);
}
