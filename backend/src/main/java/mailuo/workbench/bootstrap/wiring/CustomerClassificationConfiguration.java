package mailuo.workbench.bootstrap.wiring;

import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import mailuo.workbench.platform.directory.api.Classification;
import mailuo.workbench.platform.directory.port.out.ReferenceStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
public class CustomerClassificationConfiguration {
  record Seed(String id, String name) {}

  @Bean
  ApplicationRunner customerUnitNatureSeeder(
      ReferenceStore classifications,
      JsonMapper json,
      @Value("${mailuo.crm.unit-nature-seeds:classpath:crm/unit-natures.json}") Resource source) {
    return args -> classifications.seedClassifications(readDefaults(json, source));
  }

  private static List<Classification> readDefaults(JsonMapper json, Resource source) {
    try (var input = source.getInputStream()) {
      var ids = new HashSet<String>();
      var names = new HashSet<String>();
      return List.of(json.readValue(input, Seed[].class)).stream().map(seed -> {
        var item = new Classification(seed.id(), seed.name(), true, 0, Classification.Kind.CUSTOMER_UNIT_NATURE);
        if (!ids.add(item.id())) throw new IllegalArgumentException("单位性质种子编号重复：" + item.id());
        if (!names.add(item.name().toLowerCase(Locale.ROOT)))
          throw new IllegalArgumentException("单位性质种子名称重复：" + item.name());
        return item;
      }).toList();
    } catch (IOException | RuntimeException failure) {
      throw new IllegalStateException("无法加载单位性质种子 " + source.getDescription(), failure);
    }
  }
}
