package mailuo.workbench.business.crm.api;

import java.util.List;
import mailuo.workbench.business.crm.api.CustomerCard.Type;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.PermissionModule;
import mailuo.workbench.platform.identity.api.PermissionModule.Permission;
import mailuo.workbench.platform.identity.api.ResourceAccess;

public final class CustomerPermissions {
  public static final String FEEDBACK_READ = "customers.person.feedback.read";
  public static final String FEEDBACK_WRITE = "customers.person.feedback.write";
  public static final String ATTRIBUTES_READ = "customers.person.attributes.read";
  public static final String ATTRIBUTES_WRITE = "customers.person.attributes.write";

  private CustomerPermissions() {}

  public static String read(Type type) {
    return type == Type.PERSON ? "customers.person.read" : "customers.company.read";
  }

  public static String batchImport(Type type) {
    return type == Type.PERSON ? "customers.person.import" : "customers.company.import";
  }

  public static boolean canReadFeedback(ResourceAccess access, Actor actor, String organizationId) {
    return access.permits(actor, FEEDBACK_READ, organizationId, null)
        || access.permits(actor, FEEDBACK_WRITE, organizationId, null);
  }

  public static boolean canMaintainAttributes(ResourceAccess access, Actor actor, String organizationId,
      boolean maintainsPersonCustomers) {
    return maintainsPersonCustomers || access.permits(actor, ATTRIBUTES_WRITE, organizationId, null);
  }

  public static boolean canReadAttributes(ResourceAccess access, Actor actor, String organizationId,
      boolean maintainsPersonCustomers) {
    return canMaintainAttributes(access, actor, organizationId, maintainsPersonCustomers)
        || access.permits(actor, ATTRIBUTES_READ, organizationId, null);
  }

  public static PermissionModule module() {
    return new PermissionModule("crm-customers", "CRM 客户", List.of(
        new Permission("customers.read", "查看客户（兼容授权）", "旧版客户读取授权，仍核对任职及客户归口部门；可改授自然人／企业的独立权限。"),
        new Permission("customers.manage", "维护客户（兼容授权）", "旧版综合维护动作；各客户类型、导入及属性权限仍按实际规则判定。"),
        new Permission(read(Type.PERSON), "查看自然人客户"),
        new Permission(read(Type.COMPANY), "查看企业客户及别称"),
        new Permission(batchImport(Type.PERSON), "批量导入自然人客户"),
        new Permission(batchImport(Type.COMPANY), "批量导入企业客户"),
        new Permission(FEEDBACK_READ, "查看自然人客户历史调研记录"),
        new Permission(FEEDBACK_WRITE, "维护本人历史调研记录"),
        new Permission(ATTRIBUTES_READ, "查看自然人客户属性"),
        new Permission(ATTRIBUTES_WRITE, "维护自然人客户属性")));
  }
}
