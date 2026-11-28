package mailuo.workbench.platform.directory.port.out;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import mailuo.workbench.platform.directory.api.DirectoryRoster;
import mailuo.workbench.platform.directory.domain.EmployeeProfile;

/** 管理用的目录仓储。业务判断由目录用例负责，任职及其修正记录作为同一人员聚合保存。 */
public interface DirectoryAdminStore extends DirectoryRoster {
  record PersonHistory(Person person, EmployeeProfile profile, List<Appointment> appointments) {}

  record Roster(String personId, long version, List<Appointment> periods) {}

  record Revision(String actorId, Instant recordedAt, Appointment before, Appointment after) {}

  record Assignee(String id, String displayName, String organizationId) {}

  /** 只含指定时点可办理工作的任职；已离职员工保留名称，任职列表为空。 */

  List<PersonAppointments> personAppointments(Collection<String> personIds, Instant at);

  List<PersonAppointments> personAppointmentsByExactNameOrId(String query, Instant at);

  List<Assignee> availableAssignees(String employeeId, List<String> managedOrganizations, boolean companyWide);
  List<Assignee> availableAssigneesByExactNameOrId(String literal);

  List<PersonHistory> allPeopleWithHistory();

  java.util.Optional<EmployeeProfile> findEmployeeProfile(String personId);
  java.util.Optional<Instant> offboardingStartedAt(String personId);
  void startOffboarding(String personId, Instant effectiveAt);
  void finishOffboarding(String personId);

  @Override
  default boolean unavailableForWork(String personId) {
    return offboardingStartedAt(personId).isPresent()
        || findEmployeeProfile(personId)
            .filter(p -> p.employmentStatus() == EmployeeProfile.EmploymentStatus.LEFT)
            .isPresent();
  }

  List<Organization> allOrganizations();

  List<Position> allPositions();

  default void ensurePerson(String id, String name) {
    ensurePerson(id, name, null);
  }

  void ensurePerson(String id, String name, EmployeeProfile profile);

  default void ensureOrganization(String id, String name, String parent) {
    ensureOrganization(new Organization(id, name, parent));
  }

  void ensureOrganization(Organization organization);

  void ensurePosition(String id, String name, String organizationId);

  void updateOrganization(Organization organization);

  void updatePosition(String id, String name, String organizationId);

  void updatePerson(String id, String name, EmployeeProfile profile);

  boolean hasHomeOrganization(String id);

  boolean managesOrganization(String personId);

  boolean hasOrganizationHistory(String id);

  boolean hasPositionHistory(String id);

  boolean hasPersonHistory(String id);

  List<Appointment> periodsForPosition(String id);

  void deleteOrganization(String id);

  void deletePosition(String id);

  void deletePerson(String id);

  void replaceStandingTaskSops(String positionId, Set<String> expected, Set<String> replacement);

  void changeStandingSop(String positionId, StandingSop binding, boolean bind);

  Roster roster(String personId);

  void saveRoster(Roster expected, List<Appointment> replacement, Revision revision);
}
