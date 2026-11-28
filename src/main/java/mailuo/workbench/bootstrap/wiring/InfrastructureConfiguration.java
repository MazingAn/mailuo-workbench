package mailuo.workbench.bootstrap.wiring;

import com.mongodb.client.MongoDatabase;
import java.time.Clock;
import java.util.List;
import java.io.IOException;
import mailuo.workbench.ai.modelgateway.adapter.out.sql.SqlModelStore;
import mailuo.workbench.ai.modelgateway.application.ModelGateway;
import mailuo.workbench.ai.modelgateway.domain.ModelCatalog;
import mailuo.workbench.bootstrap.http.OperationAuditFilter;
import mailuo.workbench.bootstrap.ops.DirectoryAdminOperations;
import mailuo.workbench.bootstrap.ops.TaskWorkbench;
import mailuo.workbench.bootstrap.ops.WorkstationDirectoryWriter;
import mailuo.workbench.business.crm.api.CrmPositionAccess;
import mailuo.workbench.platform.audit.adapter.out.sql.SqlOperationAudit;
import mailuo.workbench.platform.audit.port.out.OperationAuditStore;
import mailuo.workbench.platform.directory.adapter.out.mongo.MongoAssessments;
import mailuo.workbench.platform.directory.adapter.out.mongo.MongoReferences;
import mailuo.workbench.platform.directory.api.DirectoryQuery;
import mailuo.workbench.platform.directory.port.out.DirectoryAdminStore;
import mailuo.workbench.platform.directory.application.Assessments;
import mailuo.workbench.platform.directory.application.EmployeeFields;
import mailuo.workbench.platform.directory.application.ReferenceData;
import mailuo.workbench.platform.directory.port.out.ReferenceStore;
import mailuo.workbench.platform.identity.adapter.out.sql.SqlAccessStore;
import mailuo.workbench.platform.identity.adapter.out.sql.SqlPersonReferences;
import mailuo.workbench.platform.identity.api.PermissionModule;
import mailuo.workbench.platform.identity.application.AccessControl;
import mailuo.workbench.platform.identity.application.PermissionCatalog;
import mailuo.workbench.platform.identity.application.SessionAuthenticator;
import mailuo.workbench.platform.persistence.api.RelationalDatabase;
import mailuo.workbench.platform.task.adapter.out.mongo.MongoWorkTasks;
import mailuo.workbench.platform.task.application.WorkTasks;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
public class InfrastructureConfiguration {
  @Bean
  MongoReferences referenceStore(MongoDatabase database) {
    return new MongoReferences(database);
  }

  @Bean
  ReferenceData referenceData(
      MongoReferences store, AccessControl access, CrmPositionAccess positions) {
    return new ReferenceData(store, access, actor -> !positions.readableOrganizations(actor).isEmpty());
  }

  @Bean
  mailuo.workbench.platform.directory.api.DirectoryReferenceGuard identitySqlDirectoryReferences(SqlPersonReferences references) {
    return new IdentityDirectoryReferences(references);
  }
  @Bean
  mailuo.workbench.ai.modelgateway.adapter.out.sql.ModelPersonReferences modelPersonReferences(RelationalDatabase db) {
    return new mailuo.workbench.ai.modelgateway.adapter.out.sql.ModelPersonReferences(db);
  }
  @Bean
  SqlPersonReferences sqlPersonReferences(RelationalDatabase db) {
    return new SqlPersonReferences(db);
  }

  @Bean
  Assessments assessments(
      MongoDatabase db, DirectoryQuery directory, AccessControl access, Clock clock) {
    return new Assessments(new MongoAssessments(db), directory, access, clock);
  }

  @Bean
  MongoWorkTasks workTaskStore(MongoDatabase database) {
    var store = new MongoWorkTasks(database);
    store.initializeIndexes();
    return store;
  }

  @Bean
  TaskWorkbench taskWorkbench(DirectoryAdminStore directory, WorkTasks tasks, MongoWorkTasks store, Clock clock) {
    return new TaskWorkbench(directory, tasks, store, clock);
  }

  @Bean
  WorkTasks workTasks(
      MongoWorkTasks store, DirectoryQuery directory, Clock clock, AccessControl access) {
    return new WorkTasks(store, directory, clock, access);
  }

  @Bean
  ModelCatalog modelCatalog(
      @Value("${mailuo.models.catalog:${MAILUO_MODEL_CATALOG:classpath:models/company-model-providers.json}}")
      Resource source) {
    var mapper = JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
    try (var input = source.getInputStream()) {
      return mapper.readValue(input, ModelCatalog.class);
    } catch (IOException | tools.jackson.core.JacksonException invalid) {
      throw new IllegalStateException("无法加载公司模型供应商目录 " + source.getDescription(), invalid);
    }
  }

  @Bean
  ModelGateway modelGateway(
      RelationalDatabase db,
      DirectoryQuery directory,
      AccessControl access, ModelCatalog catalog,
      @Value("${mailuo.models.master-key}") String masterKey,
      @Value("${mailuo.models.default-route:${MAILUO_MODELS_DEFAULT_ROUTE:}}") String initialDefault) {
    return new ModelGateway(new SqlModelStore(db, masterKey), directory, access, initialDefault, catalog, new mailuo.workbench.ai.modelgateway.adapter.out.http.HttpModelProvider());
  }

  @Bean
  OperationAuditStore operationAudit(RelationalDatabase db) {
    return new SqlOperationAudit(db);
  }

  @Bean
  OperationAuditFilter operationAuditFilter(
      OperationAuditStore audit,
      SessionAuthenticator identity,
      DirectoryAdminOperations directory,
      RelationalDatabase relational,
      EmployeeFields fields,
      MongoWorkTasks tasks,
      WorkstationDirectoryWriter writer,
      ReferenceStore references) {
    return new OperationAuditFilter(
        audit, identity, directory, relational, fields, tasks, writer, references);
  }

  @Bean(destroyMethod = "close")
  RelationalDatabase relationalDatabase(
      @Value("${mailuo.sql.url}") String url,
      @Value("${mailuo.sql.username}") String username,
      @Value("${mailuo.sql.password}") String password,
      @Value("${mailuo.sql.pool-size:10}") int maxConnections) {
    var database = new RelationalDatabase(url, username, password, maxConnections);
    try {
      database.migrate();
      return database;
    } catch (RuntimeException | Error failure) {
      database.close();
      throw failure;
    }
  }

  @Bean
  PermissionCatalog permissionCatalog(List<PermissionModule> modules) {
    return new PermissionCatalog(modules);
  }

  @Bean
  AccessControl accessControl(RelationalDatabase db, DirectoryQuery directory, Clock clock,
      PermissionCatalog catalog) {
    return new AccessControl(new SqlAccessStore(db), new mailuo.workbench.bootstrap.wiring.DirectoryIdentityView(directory), clock, catalog);
  }
}
