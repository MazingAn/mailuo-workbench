package mailuo.workbench.bootstrap.wiring;

import com.mongodb.client.MongoDatabase;
import java.time.Clock;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import mailuo.workbench.ai.modelgateway.api.MeetingInference;
import mailuo.workbench.ai.modelgateway.application.MeetingBudgets;
import mailuo.workbench.ai.modelgateway.adapter.out.sql.SqlMeetingBudget;
import mailuo.workbench.platform.persistence.api.RelationalDatabase;
import mailuo.workbench.business.meetings.adapter.out.model.MeetingModel;
import mailuo.workbench.business.meetings.adapter.out.mongo.MongoMeetings;
import mailuo.workbench.business.meetings.api.MeetingFile.Person;
import mailuo.workbench.business.meetings.application.SmartMeetings;
import mailuo.workbench.business.meetings.port.out.MeetingPeople;
import mailuo.workbench.platform.directory.port.out.DirectoryAdminStore;
import mailuo.workbench.platform.identity.api.ResourceAccess;
import mailuo.workbench.platform.task.adapter.out.mongo.MongoMeetingWorkItems;
import mailuo.workbench.platform.task.port.out.WorkTaskStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
public class MeetingConfiguration {
  @Bean MongoMeetings meetingStore(MongoDatabase database, JsonMapper json) { return new MongoMeetings(database, json); }
  @Bean MeetingBudgets meetingBudgets(RelationalDatabase db, ResourceAccess access) {
    return new MeetingBudgets(new SqlMeetingBudget(db), access);
  }
  @Bean SmartMeetings smartMeetings(MongoMeetings store, DirectoryAdminStore directory, ResourceAccess access,
      WorkTaskStore tasks, MongoDatabase database, MeetingInference gateway, JsonMapper json, Clock clock,
      @Value("${mailuo.meetings.zone:Asia/Shanghai}") String zone) {
    var people = new MeetingPeople() {
      public Optional<Employee> active(String id) {
        return directory.findPerson(id).filter(p -> !directory.unavailableForWork(id)).map(p -> new Employee(
            new Person(id, p.displayName()), directory.homeOrganizationOf(id).orElseGet(() ->
                directory.appointmentsAt(id, clock.instant()).stream().map(a -> a.organizationId()).sorted().findFirst().orElse(null))));
      }
      public List<Person> search(String query) {
        var q = query.toLowerCase(Locale.ROOT);
        return directory.availableAssignees("", List.of(), true).stream()
            .filter(p -> p.id().toLowerCase(Locale.ROOT).contains(q) || p.displayName().toLowerCase(Locale.ROOT).contains(q))
            .limit(80).map(p -> new Person(p.id(), p.displayName())).toList();
      }
    };
    return new SmartMeetings(store, people, new MongoMeetingWorkItems(database, tasks, clock),
        new MeetingModel(gateway, json, clock.withZone(ZoneId.of(zone))), access, clock.withZone(ZoneId.of(zone)));
  }
}
