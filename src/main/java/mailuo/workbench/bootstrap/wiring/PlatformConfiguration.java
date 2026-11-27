package mailuo.workbench.bootstrap.wiring;

import com.mongodb.ConnectionString;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import mailuo.workbench.ai.enterpriseagent.api.SecurityReviewPlugin;
import mailuo.workbench.ai.enterpriseagent.application.EnterpriseReportAccess;
import mailuo.workbench.ai.enterpriseagent.application.SecurityReview;
import mailuo.workbench.platform.directory.adapter.out.mongo.MongoDirectory;
import mailuo.workbench.platform.directory.adapter.out.mongo.MongoEmployeeFields;
import mailuo.workbench.platform.directory.api.DirectoryQuery;
import mailuo.workbench.platform.directory.application.EmployeeFields;
import mailuo.workbench.platform.evidence.adapter.out.fs.FileOriginalStore;
import mailuo.workbench.platform.evidence.port.out.OriginalStore;
import mailuo.workbench.platform.identity.adapter.in.http.EmployeeSessionController;
import mailuo.workbench.platform.identity.adapter.out.mongo.MongoIdentityStore;
import mailuo.workbench.platform.identity.api.Identity;
import mailuo.workbench.platform.identity.api.ResourceAccess;
import mailuo.workbench.platform.identity.api.TaskAccess;
import mailuo.workbench.platform.identity.api.TaskAccessSource;
import mailuo.workbench.platform.identity.application.EmployeeTaskAccess;
import mailuo.workbench.platform.identity.application.SessionAuthenticator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class PlatformConfiguration {
  @Bean
  Clock workstationClock() {
    return Clock.systemUTC();
  }

  @Bean
  ConnectionString companyConnection(@Value("${mailuo.mongodb.uri}") String uri) {
    var connection = new ConnectionString(uri);
    if (connection.getDatabase() == null) {
      throw new IllegalArgumentException(
          "mailuo.mongodb.uri must include the company database name");
    }
    return connection;
  }

  @Bean(destroyMethod = "close")
  MongoClient companyMongoClient(ConnectionString connection) {
    return MongoClients.create(connection);
  }

  @Bean
  MongoDatabase companyDatabase(MongoClient client, ConnectionString connection) {
    return client.getDatabase(connection.getDatabase());
  }

  @Bean
  MongoDirectory directory(MongoDatabase database) {
    return new MongoDirectory(database);
  }

  @Bean
  mailuo.workbench.platform.directory.api.WorkplacePeople workplacePeople(
      mailuo.workbench.platform.directory.port.out.DirectoryAdminStore directory,
      mailuo.workbench.platform.identity.port.out.AccountAdminStore accounts, Clock clock) {
    return new mailuo.workbench.platform.directory.application.WorkplaceDirectory(
        directory, accounts::protectedAdministratorIds, clock);
  }

  @Bean
  EmployeeFields employeeFields(MongoDatabase database) {
    return new EmployeeFields(new MongoEmployeeFields(database));
  }

  @Bean
  MongoIdentityStore identityStore(MongoDatabase database) {
    return new MongoIdentityStore(database);
  }

  @Bean
  SessionAuthenticator employeeIdentity(
      MongoIdentityStore store,
      Clock clock,
      DirectoryQuery directory,
      mailuo.workbench.platform.identity.application.AccessControl access) {
    var authenticator = new SessionAuthenticator(store, clock, new DirectoryIdentityView(directory));
    authenticator.usePermissions(access::resolve);
    return authenticator;
  }

  @Bean
  EmployeeSessionController employeeSessions(SessionAuthenticator identity) {
    return new EmployeeSessionController(identity);
  }

  @Bean
  TaskAccess taskAccess(Identity identity, List<TaskAccessSource> domains) {
    return new EmployeeTaskAccess(identity, domains);
  }

  @Bean
  EnterpriseReportAccess enterpriseReportAccess(
      @Value("${mailuo.enterprise.report-token:${MAILUO_ENTERPRISE_REPORT_TOKEN:}}") String serviceKey,
      ResourceAccess access) {
    return new EnterpriseReportAccess(serviceKey, access);
  }

  @Bean
  SecurityReview securityReview(
      @Value("${mailuo.audit.plugin:}") String configuredPluginId,
      List<SecurityReviewPlugin> plugins) {
    return new SecurityReview(configuredPluginId, plugins);
  }

  @Bean
  OriginalStore originalStore(@Value("${mailuo.originals.root}") Path root) throws IOException {
    return new FileOriginalStore(root);
  }
}
