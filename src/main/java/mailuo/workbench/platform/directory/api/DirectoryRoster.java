package mailuo.workbench.platform.directory.api;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

/** 跨领域只读目录；不暴露人员、组织、岗位的仓储写入能力。 */
public interface DirectoryRoster extends DirectoryQuery {
  record PersonAppointments(Person person, List<Appointment> current) {
    public PersonAppointments { current = List.copyOf(current); }
  }
  List<PersonAppointments> personAppointments(Collection<String> personIds, Instant at);
  List<PersonAppointments> personAppointmentsByExactNameOrId(String query, Instant at);
  List<Organization> allOrganizations();
  List<Position> allPositions();
}
