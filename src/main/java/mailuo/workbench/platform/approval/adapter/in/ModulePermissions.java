package mailuo.workbench.platform.approval.adapter.in;

import java.util.List;
import mailuo.workbench.platform.identity.api.PermissionModule;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 由能力所属模块发布真实可授予的动作，不代替用例内的资源授权。 */
@PermissionModule.Source
@Configuration(value = "approvalsPermissionModuleConfiguration", proxyBeanMethods = false)
public class ModulePermissions {
  @Bean PermissionModule approvalsPermissionModule() {
    return new PermissionModule("approvals", "审批", List.of(
        new PermissionModule.Permission("approvals.review", "处理审批", "仍需符合审批单的办理人、范围、版本和当前状态。")));
  }
}
