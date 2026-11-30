package mailuo.workbench.business.crm.adapter.in;

import mailuo.workbench.business.crm.api.CustomerPermissions;
import mailuo.workbench.platform.identity.api.PermissionModule;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@PermissionModule.Source
@Configuration(value = "crmPermissionModuleConfiguration", proxyBeanMethods = false)
public class ModulePermissions {
  @Bean PermissionModule crmCustomerPermissions() { return CustomerPermissions.module(); }
}
