package mailuo.workbench.bootstrap.wiring;

import com.mongodb.client.MongoDatabase;
import java.time.Clock;
import mailuo.workbench.business.contracts.adapter.out.mongo.MongoContractRegister;
import mailuo.workbench.business.contracts.adapter.out.mongo.MongoContractAgentSessions;
import mailuo.workbench.business.contracts.adapter.out.ai.GatewayContractModel;
import mailuo.workbench.business.contracts.application.ContractIntakeAgent;
import mailuo.workbench.ai.modelgateway.application.ModelGateway;
import mailuo.workbench.business.crm.api.CustomerContracts;
import mailuo.workbench.business.contracts.api.ContractPermissions;
import mailuo.workbench.business.contracts.api.ContractReviews;
import mailuo.workbench.business.contracts.application.ContractManagement;
import mailuo.workbench.business.contracts.application.LatestSignedContracts;
import mailuo.workbench.business.contracts.application.CustomerSignedContracts;
import mailuo.workbench.business.crm.api.CustomerIdentityQuery;
import mailuo.workbench.business.contracts.port.out.SignedContractRegister;
import mailuo.workbench.platform.identity.api.SharedBusinessReader;
import mailuo.workbench.business.contracts.adapter.out.document.ContractScanOcr;
import mailuo.workbench.business.contracts.application.ContractIntakeService;
import mailuo.workbench.business.contracts.application.ContractFulfillment;
import mailuo.workbench.business.contracts.port.out.ContractLifecycleStore;
import mailuo.workbench.business.contracts.port.out.ContractMaterials;
import mailuo.workbench.business.contracts.application.ContractRegistration;
import mailuo.workbench.business.contracts.port.out.ContractRegister;
import mailuo.workbench.business.crm.adapter.out.mongo.MongoCustomerRelationships;
import mailuo.workbench.business.crm.api.CrmPositionAccess;
import mailuo.workbench.business.crm.api.CustomerAssignees;
import mailuo.workbench.business.crm.api.CustomerDirectory;
import mailuo.workbench.business.crm.api.CustomerLinks;
import mailuo.workbench.business.crm.api.MarketCustomerAccess;
import mailuo.workbench.business.crm.application.CustomerRelationships;
import mailuo.workbench.business.crm.application.MarketCustomers;
import mailuo.workbench.business.crm.port.out.CustomerRelationshipStore;
import mailuo.workbench.business.crm.api.MarketPositions;
import mailuo.workbench.business.workforce.port.out.FollowUpStore;
import mailuo.workbench.platform.directory.api.DirectoryQuery;
import mailuo.workbench.platform.evidence.api.OriginalFiles;
import mailuo.workbench.platform.identity.api.ContentLabelPolicy;
import mailuo.workbench.platform.identity.api.PermissionModule;
import mailuo.workbench.platform.identity.api.ResourceAccess;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.beans.factory.annotation.Value;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
public class CustomerRelationshipConfiguration {

  @Bean ContractManagement contractManagement(ContractMaterials materials, CustomerDirectory customers,
      CrmPositionAccess positions, ResourceAccess access, ContentLabelPolicy labels, OriginalFiles originals, ContractReviews reviews) {
    return new ContractManagement(materials, customers, positions, access, labels, originals, reviews);
  }
  @Bean LatestSignedContracts latestSignedContracts(SignedContractRegister register, ContractManagement management, SharedBusinessReader employees) {
    return new LatestSignedContracts(register, management, employees);
  }
  @Bean mailuo.workbench.business.contracts.application.ContractAmountRegister contractAmountRegister(
      SignedContractRegister register, ContractManagement management, SharedBusinessReader employees) {
    return new mailuo.workbench.business.contracts.application.ContractAmountRegister(register, management, employees);
  }
  @Bean CustomerSignedContracts customerSignedContracts(CustomerIdentityQuery customers, LatestSignedContracts contracts, SharedBusinessReader employees) {
    return new CustomerSignedContracts(customers, contracts, employees);
  }
  @Bean(destroyMethod="close") ContractScanOcr sharedOcr(
      @Value("${mailuo.contract.ocr.python:${MAILUO_CONTRACT_OCR_PYTHON:}}") String python,
      @Value("${mailuo.contract.ocr.models:${MAILUO_CONTRACT_OCR_MODELS:}}") String models,
      @Value("${mailuo.contract.ocr.device:${MAILUO_CONTRACT_OCR_DEVICE:auto}}") String device, JsonMapper json) {
    return new ContractScanOcr(python,models,device,json);
  }
  @Bean ContractIntakeService contractIntake(ContractManagement contracts, ContractRegister register, OriginalFiles originals,
      Clock clock, ContractScanOcr ocr, JsonMapper json, GatewayContractModel model) {
    return new ContractIntakeService(contracts, register, originals, clock,
        new mailuo.workbench.business.contracts.adapter.out.document.LocalContractDocuments(contracts, clock, ocr, model, json));
  }
  @Bean ContractFulfillment contractFulfillment(ContractManagement contracts, ContractLifecycleStore store, Clock clock) {
    return new ContractFulfillment(contracts, store, clock);
  }
  @Bean mailuo.workbench.business.contracts.application.ContractIntakeDrafts contractIntakeDrafts(
      ContractIntakeService intake, OriginalFiles originals,
      mailuo.workbench.business.contracts.port.out.ContractIntakeDraftStore drafts) {
    return new mailuo.workbench.business.contracts.application.ContractIntakeDrafts(intake, originals,
        drafts);
  }
  @Bean mailuo.workbench.business.contracts.port.out.ContractIntakeDraftStore contractIntakeDraftStore(MongoDatabase db, JsonMapper json) {
    return new mailuo.workbench.business.contracts.adapter.out.mongo.MongoContractIntakeDrafts(db, json);
  }
  @Bean GatewayContractModel contractModel(ModelGateway gateway) { return new GatewayContractModel(gateway); }
  @Bean ContractIntakeAgent contractIntakeAgent(GatewayContractModel model, JsonMapper json, MongoDatabase db, Clock clock,
      @Value("${mailuo.contracts.follow-up.zone:Asia/Shanghai}") String zone) {
    return new ContractIntakeAgent(model, json, clock.withZone(java.time.ZoneId.of(zone)),
        new MongoContractAgentSessions(db, json, clock));
  }
  @Bean MongoCustomerRelationships customerRelationshipStore(MongoDatabase db) {
    return new MongoCustomerRelationships(db);
  }

  @Bean MongoContractRegister contractRegister(MongoDatabase db) {
    return new MongoContractRegister(db);
  }

  @Bean CustomerLinks customerLinks(CustomerRelationshipStore people, ContractRegister contracts, FollowUpStore followUps) {
    return customerId -> people.hasPeople(customerId) || contracts.hasContracts(customerId) || followUps.hasHistory(customerId);
  }

  @Bean CustomerRelationships customerRelationships(CustomerDirectory customers, CustomerRelationshipStore people,
      CustomerContracts contracts, CrmPositionAccess access, CustomerAssignees staff, MarketCustomerAccess market) {
    return new CustomerRelationships(customers, people, contracts, access, staff, market);
  }

  @Bean MarketCustomers marketCustomers(CustomerRelationshipStore relationships, MarketPositions positions, DirectoryQuery directory) {
    return new MarketCustomers(relationships, positions, directory);
  }

  @Bean ContractRegistration contractRegistration(ContractRegister register, CustomerDirectory customers,
      CrmPositionAccess access, Clock clock) {
    return new ContractRegistration(register, customers, access, clock);
  }
}
