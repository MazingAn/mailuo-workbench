package mailuo.workbench.ai.modelgateway.adapter.in;

import java.util.List;
import mailuo.workbench.platform.identity.api.PermissionModule;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 由能力所属模块发布真实可授予的动作，不代替用例内的资源授权。 */
@PermissionModule.Source
@Configuration(value = "modelsPermissionModuleConfiguration", proxyBeanMethods = false)
public class ModulePermissions {
  @Bean PermissionModule modelsPermissionModule() {
    return new PermissionModule("models", "模型配置", List.of(
        new PermissionModule.Permission("models.manage", "管理模型配置", "配置供应商、默认模型、员工额度和用量，不授予合同或客户资料权限。")));
  }
}
