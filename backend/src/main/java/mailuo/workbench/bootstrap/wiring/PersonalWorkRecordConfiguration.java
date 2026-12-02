package mailuo.workbench.bootstrap.wiring;

import com.mongodb.client.MongoDatabase;
import mailuo.workbench.business.projects.application.MyProjects;
import mailuo.workbench.business.workrecords.adapter.out.mongo.MongoPersonalRecords;
import mailuo.workbench.business.workrecords.application.PersonalWorkRecords;
import org.springframework.context.annotation.*;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
public class PersonalWorkRecordConfiguration {
  @Bean PersonalWorkRecords personalWorkRecords(MongoDatabase database, JsonMapper json, MyProjects projects) {
    return new PersonalWorkRecords(new MongoPersonalRecords(database, json), projects::participates);
  }
}
