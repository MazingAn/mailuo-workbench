package mailuo.workbench.bootstrap.wiring;

import mailuo.workbench.platform.workflow.api.SopInputHandler;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@ComponentScan(basePackages = "mailuo.workbench", useDefaultFilters = false,
    includeFilters = @ComponentScan.Filter(SopInputHandler.Entry.class))
public class SopEntryConfiguration {}
