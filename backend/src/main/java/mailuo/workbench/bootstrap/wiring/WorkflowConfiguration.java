package mailuo.workbench.bootstrap.wiring;

import com.mongodb.client.MongoDatabase;
import java.time.Clock;
import java.util.List;
import mailuo.workbench.business.crm.application.CustomerCreationUnit;
import mailuo.workbench.business.workforce.application.MarketFollowUpUnit;
import mailuo.workbench.business.office.application.EmployeeOfficeRequests;
import mailuo.workbench.business.contracts.application.ContractManagement;
import mailuo.workbench.business.contracts.application.ContractSubmissionUnit;
import mailuo.workbench.business.contracts.api.ContractFile;
import mailuo.workbench.business.contracts.api.ContractReviews;
import mailuo.workbench.business.filework.api.FileWork;
import mailuo.workbench.business.filework.application.FileWorkUnits;
import mailuo.workbench.business.fileverification.application.FileVerificationUnit;
import mailuo.workbench.platform.evidence.api.OriginalFiles;
import mailuo.workbench.platform.approval.adapter.out.mongo.MongoApprovalStore;
import mailuo.workbench.platform.approval.api.Approvals;
import mailuo.workbench.platform.approval.api.WorkItem;
import mailuo.workbench.platform.approval.application.ApprovalService;
import mailuo.workbench.platform.approval.application.ApprovalUnits;
import mailuo.workbench.platform.approval.application.ResourceReviewService;
import mailuo.workbench.platform.approval.api.ResourceReviews;
import mailuo.workbench.platform.approval.port.out.ApprovalStore;
import mailuo.workbench.platform.directory.api.DirectoryQuery;
import mailuo.workbench.platform.identity.api.ResourceAccess;
import mailuo.workbench.platform.identity.api.ContentLabelPolicy;
import mailuo.workbench.platform.task.api.TaskCreation;
import mailuo.workbench.platform.task.application.TaskCreationUnit;
import mailuo.workbench.platform.task.application.WorkTasks;
import mailuo.workbench.platform.task.domain.WorkTask;
import mailuo.workbench.platform.submission.adapter.out.mongo.MongoFileSubmissions;
import mailuo.workbench.platform.submission.api.ManualFiles;
import mailuo.workbench.platform.submission.application.ManualFileService;
import mailuo.workbench.platform.workflow.adapter.out.mongo.MongoSopDefinitions;
import mailuo.workbench.platform.workflow.adapter.out.mongo.MongoComponentDefinitions;
import mailuo.workbench.platform.workflow.api.ComponentDefinitions;
import mailuo.workbench.platform.workflow.api.SopDefinitions;
import mailuo.workbench.platform.workflow.api.WorkUnit;
import mailuo.workbench.platform.workflow.api.Workflows;
import mailuo.workbench.platform.workflow.application.SequentialWorkflows;
import mailuo.workbench.platform.workflow.application.WorkflowTransactions;
import mailuo.workbench.platform.workflow.adapter.out.mongo.MongoWorkflowRunStore;
import mailuo.workbench.platform.workflow.port.out.WorkflowRunStore;
import mailuo.workbench.bootstrap.ops.SopRunInputs;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class WorkflowConfiguration {
  @Bean WorkUnit<ContractFile.Submission,ContractFile.Item> submitContract(ContractManagement contracts) {
    return ContractSubmissionUnit.create(contracts);
  }
  @Bean
  MongoApprovalStore approvalStore(MongoDatabase database, tools.jackson.databind.json.JsonMapper json) {
    var store = new MongoApprovalStore(database, json);
    store.initializeIndexes();
    return store;
  }

  @Bean
  WorkUnit<WorkItem, Approvals.Approved> reviewWorkItem(ApprovalStore store, DirectoryQuery directory, Clock clock) {
    return ApprovalUnits.review(store, directory::homeOrganizationOf, clock);
  }

  @Bean
  WorkUnit<Approvals.Approved, Approvals.Handoff> handoffWorkItem() {
    return ApprovalUnits.handoff();
  }

  @Bean
  Approvals approvals(ApprovalStore store, SopDefinitions definitions, Workflows workflows, Clock clock, WorkflowRunStore runs) {
    return new ApprovalService(store, definitions, workflows, clock, runs::decided);
  }

  @Bean
  ResourceReviews resourceReviews(ApprovalStore store, Clock clock) {
    return new ResourceReviewService(store, clock);
  }

  @Bean ContractReviews contractReviews(ResourceReviews reviews) { return new ContractReviews(reviews); }

  @Bean
  MongoFileSubmissions fileRevisions(MongoDatabase database) {
    var store = new MongoFileSubmissions(database);
    store.initializeIndexes();
    return store;
  }

  @Bean
  ManualFiles manualFiles(MongoFileSubmissions revisions, OriginalFiles originals,
      ResourceAccess access, ContentLabelPolicy labelAccess, Clock clock) {
    return new ManualFileService(revisions, originals, access, labelAccess, clock);
  }

  @Bean
  WorkUnit<FileWork.Input, FileWork.Result> submitFile(ManualFiles files) {
    return FileWorkUnits.submit(files);
  }

  @Bean
  WorkUnit<FileWork.Result, FileWork.Result> verifyFile() {
    return FileVerificationUnit.information();
  }

  @Bean
  WorkUnit<TaskCreation, WorkTask> createWorkTask(WorkTasks tasks) {
    return TaskCreationUnit.create(tasks);
  }

  @Bean
  ComponentDefinitions componentDefinitions(MongoDatabase database) {
    return new MongoComponentDefinitions(database);
  }

  @Bean
  WorkflowRunStore workflowRuns(MongoDatabase database, Clock clock) {
    var store = new MongoWorkflowRunStore(database, clock);
    store.initializeIndexes();
    return store;
  }

  @Bean
  WorkflowTransactions workflowTransactions(WorkflowRunStore runs, SopRunInputs inputs, ApprovalStore approvals,
      tools.jackson.databind.json.JsonMapper json) {
    return new WorkflowTransactions(runs, inputs::requestKey, inputs::fingerprintInput, json,
        id -> approvals.find(id).orElseThrow(() -> new IllegalStateException("审批单不存在")), inputs::usesBusinessIdentity);
  }

  @Bean
  Workflows workflows(List<WorkUnit<?, ?>> units, ComponentDefinitions components, WorkflowTransactions transactions) {
    var workflows = transactions.advise(new SequentialWorkflows(units, components::find));
    for (var component : List.of(CustomerCreationUnit.component(), ContractSubmissionUnit.component(),
        MarketFollowUpUnit.component())) {
      workflows.validate(component);
      components.register(component);
    }
    return workflows;
  }

  @Bean
  SopDefinitions sopDefinitions(MongoDatabase database, Workflows workflows) {
    var store = new MongoSopDefinitions(database);
    for (var definition : List.of(FileWorkUnits.example(), FileVerificationUnit.example(),
        TaskCreationUnit.example(), CustomerCreationUnit.example(), ContractSubmissionUnit.sop(), MarketFollowUpUnit.sop(),
        EmployeeOfficeRequests.sop(ApprovalUnits.REVIEW))) {
      workflows.validate(definition);
      store.register(definition);
    }
    return store;
  }
}
