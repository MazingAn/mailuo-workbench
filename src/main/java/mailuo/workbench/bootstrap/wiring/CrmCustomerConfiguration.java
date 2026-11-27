package mailuo.workbench.bootstrap.wiring;

import com.mongodb.client.MongoDatabase;
import java.io.IOException;
import java.time.Clock;
import java.util.List;
import mailuo.workbench.business.crm.adapter.out.mongo.MongoCustomerAttributesStore;
import mailuo.workbench.business.crm.adapter.out.mongo.MongoCustomerCareerStore;
import mailuo.workbench.business.crm.adapter.out.mongo.MongoCustomerFeedbackStore;
import mailuo.workbench.business.crm.adapter.out.mongo.MongoCustomers;
import mailuo.workbench.business.crm.api.CrmPositionAccess;
import mailuo.workbench.business.crm.api.CustomerFeedback.Dimension;
import mailuo.workbench.business.crm.api.CustomerLinks;
import mailuo.workbench.business.crm.api.CustomerPermissions;
import mailuo.workbench.business.crm.application.CustomerAttributesService;
import mailuo.workbench.business.crm.application.CrmCustomers;
import mailuo.workbench.business.crm.application.CustomerCareers;
import mailuo.workbench.business.crm.application.CustomerCreationUnit;
import mailuo.workbench.business.crm.application.CustomerFeedbackCatalog;
import mailuo.workbench.business.crm.application.CustomerFeedbackService;
import mailuo.workbench.business.crm.application.CustomerImports;
import mailuo.workbench.business.crm.port.out.CustomerStore;
import mailuo.workbench.business.crm.port.out.CustomerCareerStore;
import mailuo.workbench.business.crm.port.out.CustomerAttributesStore;
import mailuo.workbench.business.crm.port.out.CustomerFeedbackStore;
import mailuo.workbench.platform.directory.api.DirectoryQuery;
import mailuo.workbench.platform.directory.api.Classification.Kind;
import mailuo.workbench.business.crm.api.CustomerCard;
import mailuo.workbench.platform.directory.port.out.ReferenceStore;
import mailuo.workbench.platform.workflow.api.WorkUnit;
import mailuo.workbench.platform.identity.api.PermissionModule;
import mailuo.workbench.platform.identity.api.ResourceAccess;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
public class CrmCustomerConfiguration {

  @Bean
  MongoCustomers customerStore(MongoDatabase database) {
    return new MongoCustomers(database);
  }

  @Bean
  CrmCustomers crmCustomers(CustomerStore store, DirectoryQuery directory, ReferenceStore categories,
      CrmPositionAccess positions, CustomerLinks links, Clock clock) {
    return new CrmCustomers(store, directory, (type, id) -> categories.isEnabledClassification(id, Kind.GENERAL)
        || type == CustomerCard.Type.COMPANY && categories.isEnabledClassification(id, Kind.CUSTOMER_UNIT_NATURE),
        positions, links, clock);
  }

  @Bean
  CustomerCareerStore customerCareerStore(MongoDatabase database) {
    return new MongoCustomerCareerStore(database);
  }

  @Bean
  CustomerCareers customerCareers(CrmCustomers customers, CrmPositionAccess positions, CustomerCareerStore store) {
    return new CustomerCareers(customers, positions, store);
  }

  @Bean
  CustomerFeedbackStore customerFeedbackStore(MongoDatabase database) {
    return new MongoCustomerFeedbackStore(database);
  }

  @Bean
  CustomerFeedbackCatalog customerFeedbackCatalog(JsonMapper json) throws IOException {
    try (var input = new ClassPathResource("crm/customer-attribute-dimensions.json").getInputStream()) {
      return new CustomerFeedbackCatalog(List.of(json.readValue(input, Dimension[].class)));
    }
  }

  @Bean
  CustomerFeedbackService customerFeedback(CrmCustomers customers, ResourceAccess access, DirectoryQuery directory,
      CustomerFeedbackStore store, CustomerFeedbackCatalog catalog, Clock clock) {
    return new CustomerFeedbackService(customers, access, directory, store, catalog, clock);
  }

  @Bean
  CustomerAttributesStore customerAttributesStore(MongoDatabase database) {
    return new MongoCustomerAttributesStore(database);
  }

  @Bean
  CustomerAttributesService customerAttributes(CrmCustomers customers, ResourceAccess access, CrmPositionAccess positions,
      DirectoryQuery directory, CustomerAttributesStore store, CustomerFeedbackCatalog catalog, Clock clock) {
    return new CustomerAttributesService(customers, access, positions, directory, store, catalog, clock);
  }

  @Bean
  CustomerImports customerImports(CrmCustomers customers, CustomerStore store, CrmPositionAccess positions) {
    return new CustomerImports(customers, store, positions);
  }

  @Bean
  WorkUnit<CustomerCard, CustomerCard> createCustomer(CrmCustomers customers) {
    return CustomerCreationUnit.create(customers);
  }
}
