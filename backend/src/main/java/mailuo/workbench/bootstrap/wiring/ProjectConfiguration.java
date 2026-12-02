package mailuo.workbench.bootstrap.wiring;

import com.mongodb.client.MongoDatabase;
import java.io.IOException;
import java.time.Clock;
import java.util.List;
import mailuo.workbench.business.projects.adapter.out.mongo.MongoProjects;
import mailuo.workbench.business.projects.adapter.out.mongo.MongoProjectExecution;
import mailuo.workbench.business.projects.api.ProjectFile.Template;
import mailuo.workbench.business.projects.api.ProjectFile.ContractSummary;
import mailuo.workbench.business.projects.api.ProjectReferences;
import mailuo.workbench.business.projects.application.*;
import mailuo.workbench.business.projects.port.out.*;
import mailuo.workbench.business.contracts.application.ContractManagement;
import mailuo.workbench.business.crm.api.CustomerDirectory;
import mailuo.workbench.platform.directory.api.DirectoryRoster;
import mailuo.workbench.platform.identity.api.*;
import org.springframework.context.annotation.*;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
public class ProjectConfiguration {
  @Bean(initMethod="initializeIndexes")
  mailuo.workbench.business.projects.adapter.out.mongo.MongoDesignDocuments designDocuments(MongoDatabase database) {
    return new mailuo.workbench.business.projects.adapter.out.mongo.MongoDesignDocuments(database);
  }
  @Bean ProjectDesignWork projectDesignWork(Projects projects, ExecuteProjects execution, DirectoryRoster directory,
      DesignDocuments documents, mailuo.workbench.platform.task.api.ProjectWorkItems tasks, Clock clock) {
    return new ProjectDesignWork(projects,execution,directory,documents,tasks,clock);
  }
  @Bean MongoProjects projectStore(MongoDatabase database, JsonMapper json) { return new MongoProjects(database, json); }
  @Bean MyProjects myProjects(ProjectStore projects, ProjectExecutionStore plans,
      mailuo.workbench.platform.task.api.ProjectTaskAssignments tasks, DirectoryRoster directory, GovernProjects governance) {
    return new MyProjects(projects, plans, tasks, directory, governance);
  }
  @Bean MongoProjectExecution projectExecutionStore(MongoDatabase database,JsonMapper json){return new MongoProjectExecution(database,json);}
  @Bean ExecuteProjects executeProjects(Projects projects,ProjectExecutionStore store,ResourceAccess access,DirectoryRoster directory,Clock clock,
      @org.springframework.beans.factory.annotation.Value("${mailuo.projects.zone:Asia/Shanghai}") String zone){return new ExecuteProjects(projects,store,access,directory,clock.withZone(java.time.ZoneId.of(zone)));}
  @Bean ProjectTemplates projectTemplates(JsonMapper json) throws IOException {
    try (var input = new ClassPathResource("projects/templates-v1.json").getInputStream()) {
      return new ProjectTemplates(List.of(json.readValue(input, Template[].class)));
    }
  }
  @Bean ProjectContracts projectContracts(ContractManagement files) {
    return new ProjectContracts() {
      private Contract summary(mailuo.workbench.business.contracts.api.ContractFile.Item item) {
        return new Contract(item.id(), item.number(), item.title(), item.customerId(), item.revision());
      }
      @Override public List<Contract> page(Actor actor, int offset, int limit) {
        return files.list(actor, offset, limit, false).stream().map(this::summary).toList();
      }
      @Override public Contract requireReadable(Actor actor, String id) {
        try { return summary(files.item(actor, id)); }
        catch (ContractManagement.Missing unavailable) { throw new ProjectReferences.Missing(); }
      }
      @Override public ContractSummary readableSummary(Actor actor, String id) {
        try {
          var visible = files.readableMaterial(actor, id);
          var item = visible.contract();
          var intake = visible.intake();
          return new ContractSummary(id, item.number(), item.title(), item.revision(), visible.amount(),
              visible.currency(), visible.amountSource(), item.signedOn(), item.fulfillmentStatus().name(),
              intake == null ? null : intake.summary(), intake == null ? null : intake.deliveryCycle(),
              visible.technicalExcerpt(), visible.technicalSource(), visible.filename(), item.canViewDraft(),
              item.canViewDraft() && item.canMaintainFulfillment() || item.canFinance());
        } catch (ContractManagement.Missing unavailable) { throw new ProjectReferences.Missing(); }
      }
      @Override public boolean readableForConversation(Actor actor, String id) {
        try { files.readOnlyItem(actor, id); return true; }
        catch (ContractManagement.Missing | mailuo.workbench.platform.identity.api.AccessDenied hidden) { return false; }
      }
      @Override public Contract forConversation(Actor actor, String id) {
        try { return summary(files.readOnlyItem(actor, id)); }
        catch (ContractManagement.Missing hidden) { throw new ProjectReferences.Missing(); }
      }
    };
  }
  @Bean Projects projects(ProjectStore store, ProjectTemplates templates, ResourceAccess access,
      DirectoryRoster directory, CustomerDirectory customers, ProjectContracts contracts, Clock clock) {
    return new Projects(store, templates, access, directory, customers, contracts, clock);
  }
  @Bean ContractProjectActions contractProjectActions(Projects projects, ProjectStore store, ProjectContracts contracts,
      DirectoryRoster directory, CustomerDirectory customers, ProjectTemplates templates) {
    return new ContractProjectActions(projects, store, contracts, directory, customers, templates);
  }
}
