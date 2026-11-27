package mailuo.workbench.platform.metrics.adapter.in;

import java.util.List;
import mailuo.workbench.platform.identity.api.PermissionModule;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 由能力所属模块发布真实可授予的动作，不代替用例内的资源授权。 */
@PermissionModule.Source
@Configuration(value = "reportsPermissionModuleConfiguration", proxyBeanMethods = false)
public class ModulePermissions {
  @Bean PermissionModule reportsPermissionModule() {
    return new PermissionModule("reports", "公司报表", List.of(
        new PermissionModule.Permission("reports.company.read", "查看公司报表", "查询已开放的公司汇总与明细；明细仍经过来源领域授权。")));
  }
}
