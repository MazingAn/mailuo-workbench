package mailuo.workbench.bootstrap.wiring;

import com.mongodb.client.MongoDatabase;
import java.time.Clock;
import mailuo.workbench.bootstrap.ops.CustomerInterviewActions;
import mailuo.workbench.business.crm.application.CrmCustomers;
import mailuo.workbench.business.workforce.adapter.out.mongo.MongoInterviewActions;
import mailuo.workbench.business.workforce.port.out.InterviewActionStore;
import mailuo.workbench.platform.task.application.WorkTasks;
import tools.jackson.databind.json.JsonMapper;
import mailuo.workbench.business.crm.api.CrmPositionAccess;
import mailuo.workbench.business.crm.api.CustomerDirectory;
import mailuo.workbench.business.workforce.adapter.out.mongo.MongoCommercialStaff;
import mailuo.workbench.business.workforce.adapter.out.mongo.MongoFollowUps;
import mailuo.workbench.business.workforce.api.MarketFollowUp;
import mailuo.workbench.business.workforce.application.CommercialWorkforce;
import mailuo.workbench.business.workforce.application.CustomerFollowUpHistory;
import mailuo.workbench.business.workforce.application.MarketFollowUpUnit;
import mailuo.workbench.business.workforce.application.MarketFollowUps;
import mailuo.workbench.business.workforce.port.out.FollowUpStore;
import mailuo.workbench.business.crm.api.MarketCustomerAccess;
import mailuo.workbench.platform.directory.api.DirectoryQuery;
import mailuo.workbench.platform.directory.port.out.DirectoryAdminStore;
import mailuo.workbench.platform.directory.port.out.ReferenceStore;
import mailuo.workbench.platform.identity.api.ResourceAccess;
import mailuo.workbench.platform.task.api.TaskReferences;
import mailuo.workbench.platform.workflow.api.WorkUnit;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class CommercialWorkforceConfiguration {
  @Bean InterviewActionStore interviewActionStore(MongoDatabase db) { return new MongoInterviewActions(db); }

  @Bean CustomerInterviewActions interviewActions(CrmCustomers customers, CrmPositionAccess access,
      CustomerFollowUpHistory history, WorkTasks tasks, DirectoryQuery directory, InterviewActionStore actions, JsonMapper json) {
    return new CustomerInterviewActions(customers, access, history, tasks, directory, actions, json);
  }

  @Bean MongoFollowUps followUpStore(MongoDatabase db) {
    return new MongoFollowUps(db);
  }

  @Bean MarketFollowUps marketFollowUps(MarketCustomerAccess customers, TaskReferences tasks,
      FollowUpStore store, Clock clock) {
    return new MarketFollowUps(customers, tasks, store, clock);
  }

  @Bean WorkUnit<MarketFollowUp.Input, MarketFollowUp.Item> recordFollowUp(MarketFollowUps followUps) {
    return MarketFollowUpUnit.create(followUps);
  }

  @Bean CustomerFollowUpHistory customerFollowUpHistory(CustomerDirectory customers, CrmPositionAccess access,
      DirectoryQuery directory, FollowUpStore store,Clock clock) {
    return new CustomerFollowUpHistory(customers, access, directory, store,clock);
  }

  @Bean MongoCommercialStaff commercialStaffStore(MongoDatabase db) {
    return new MongoCommercialStaff(db);
  }

  @Bean CommercialWorkforce commercialWorkforce(DirectoryAdminStore directory, ReferenceStore references,
      ResourceAccess access, MongoCommercialStaff store, Clock clock) {
    return new CommercialWorkforce(directory, references, access, store, clock);
  }
}
