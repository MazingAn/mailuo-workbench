package mailuo.workbench.business.meetings.port.out;

import java.util.List;
import java.util.Optional;
import mailuo.workbench.business.meetings.api.MeetingFile.Person;

public interface MeetingPeople {
  record Employee(Person person, String organizationId) {}
  Optional<Employee> active(String id);
  List<Person> search(String query);
}
