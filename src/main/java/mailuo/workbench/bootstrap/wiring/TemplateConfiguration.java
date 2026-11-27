package mailuo.workbench.bootstrap.wiring;

import java.io.IOException;
import java.util.List;
import mailuo.workbench.platform.templates.application.OrganizationTemplates;
import mailuo.workbench.platform.templates.application.OrganizationTemplates.Template;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
public class TemplateConfiguration {
  @Bean
  OrganizationTemplates organizationTemplates(
      JsonMapper json,
      @Value("${mailuo.templates.organizations:classpath:templates/organizations.json}") Resource source)
      throws IOException {
    try (var input = source.getInputStream()) {
      return new OrganizationTemplates(List.of(json.readValue(input, Template[].class)));
    } catch (IOException | RuntimeException failure) {
      throw new IllegalStateException("无法加载组织架构模板 " + source.getDescription(), failure);
    }
  }
}
