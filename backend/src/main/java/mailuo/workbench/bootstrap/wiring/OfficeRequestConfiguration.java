package mailuo.workbench.bootstrap.wiring;

import com.mongodb.client.MongoDatabase;
import mailuo.workbench.business.office.adapter.out.mongo.MongoOfficeRequestStore;
import mailuo.workbench.business.office.api.OfficeRequest;
import mailuo.workbench.business.office.application.EmployeeOfficeRequests;
import mailuo.workbench.platform.approval.api.WorkItem;
import mailuo.workbench.platform.directory.api.DirectoryQuery;
import mailuo.workbench.platform.directory.api.DirectoryQuery.Position;
import mailuo.workbench.platform.evidence.api.OriginalFiles;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.workflow.api.SopInputHandler;
import mailuo.workbench.platform.workflow.api.WorkUnit;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
public class OfficeRequestConfiguration {
  @Bean EmployeeOfficeRequests employeeOfficeRequests(MongoDatabase database, JsonMapper json, OriginalFiles originals) {
    return new EmployeeOfficeRequests(new MongoOfficeRequestStore(database, json), originals);
  }
  @Bean WorkUnit<OfficeRequest.Input, WorkItem> recordOfficeRequest(EmployeeOfficeRequests requests) {
    return requests.record();
  }
  @Bean SopInputHandler.Json<OfficeRequest.Input> officeRequestEntry(DirectoryQuery directory) {
    return new SopInputHandler.Json<>() {
      public WorkUnit.Contract<OfficeRequest.Input> contract() { return EmployeeOfficeRequests.INPUT; }
      public String requestKey(OfficeRequest.Input input) { return input.requestKey().toString(); }
      public boolean canRunDirect(Actor actor) { return true; }
      public boolean canRunAt(Actor actor, Position position) { return true; }
      public void requireTarget(Actor actor, Position position, OfficeRequest.Input input) {
        if (directory.homeOrganizationOf(actor.employeeId()).isEmpty())
          throw new IllegalStateException("尚未设置本人的归属部门，请联系人事后提交");
      }
    };
  }
}
