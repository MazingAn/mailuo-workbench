package mailuo.workbench.bootstrap.wiring;

import com.mongodb.client.MongoDatabase;
import java.time.Clock;
import mailuo.workbench.platform.directory.api.DirectoryQuery;
import mailuo.workbench.platform.identity.adapter.out.mongo.MongoContentLabelStore;
import mailuo.workbench.platform.identity.api.ResourceAccess;
import mailuo.workbench.platform.identity.application.ContentLabelAccess;
import mailuo.workbench.platform.identity.port.out.ContentLabelStore;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class ContentLabelConfiguration {
  @Bean
  MongoContentLabelStore contentLabelStore(MongoDatabase database) {
    return new MongoContentLabelStore(database);
  }

  @Bean
  mailuo.workbench.platform.directory.api.DirectoryReferenceGuard labelDirectoryReferences(MongoContentLabelStore store) {
    return new IdentityDirectoryReferences(store);
  }

  @Bean
  ContentLabelAccess contentLabelAccess(
      ContentLabelStore store, DirectoryQuery directory, ResourceAccess access, Clock clock) {
    return new ContentLabelAccess(store, new mailuo.workbench.bootstrap.wiring.DirectoryIdentityView(directory), access, clock);
  }
}
