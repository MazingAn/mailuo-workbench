package mailuo.workbench.bootstrap.wiring;

import mailuo.workbench.platform.identity.api.PermissionModule;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;

@Configuration(proxyBeanMethods = false)
@ComponentScan(basePackages = "mailuo.workbench", useDefaultFilters = false,
    includeFilters = @ComponentScan.Filter(type = FilterType.ANNOTATION, classes = PermissionModule.Source.class))
public class PermissionModuleDiscovery {}
