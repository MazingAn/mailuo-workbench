package mailuo.workbench.business.contracts.adapter.in;

import mailuo.workbench.business.contracts.api.ContractPermissions;
import mailuo.workbench.platform.identity.api.PermissionModule;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@PermissionModule.Source
@Configuration(value = "contractsPermissionModuleConfiguration", proxyBeanMethods = false)
public class ModulePermissions {
  @Bean PermissionModule contractPermissions() { return ContractPermissions.module(); }
}
