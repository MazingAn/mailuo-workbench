package mailuo.workbench.bootstrap.wiring;

import com.mongodb.client.MongoDatabase;
import java.time.Clock;
import java.util.List;
import mailuo.workbench.platform.directory.port.out.DirectoryAdminStore;
import mailuo.workbench.platform.metrics.adapter.out.mongo.MongoMonthlyMetrics;
import mailuo.workbench.platform.metrics.api.MonthlyMetricProvider;
import mailuo.workbench.platform.metrics.api.MonthlyMetrics;
import mailuo.workbench.platform.task.adapter.out.mongo.MongoTaskCompletions;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class MonthlyMetricConfiguration {
  @Bean
  MongoTaskCompletions taskCompletions(MongoDatabase db) {
    var provider = new MongoTaskCompletions(db);
    provider.initializeIndexes();
    return provider;
  }

  @Bean
  MonthlyMetrics monthlyMetrics(MongoDatabase db, List<MonthlyMetricProvider> providers,
                               DirectoryAdminStore directory, Clock clock) {
    var reports = new MongoMonthlyMetrics(db, providers, directory, clock);
    reports.initializeIndexes();
    return reports;
  }
}
