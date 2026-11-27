package mailuo.workbench.platform.directory.api;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** 其他模块从这里读取人员与任职。岗位上的 SOP 标识仅用于发现常驻任务入口。 */
public interface DirectoryQuery {
  record Organization(
      String id, String displayName, String parentOrganizationId, String responsibilities,
      String managerPersonId) {
    public Organization(String id, String displayName, String parentOrganizationId) {
      this(id, displayName, parentOrganizationId, null, null);
    }

    public Organization {
      responsibilities = responsibilities == null || responsibilities.isBlank() ? null : responsibilities.strip();
      managerPersonId = managerPersonId == null || managerPersonId.isBlank() ? null : managerPersonId.strip();
      if (responsibilities != null && responsibilities.length() > 2000)
        throw new IllegalArgumentException("部门职责不能超过 2000 个字符");
    }
  }

  record Person(String id, String displayName) {}

  record AssignmentPerson(String id, String displayName, boolean available) {}

  record StandingSop(String sopId, int version) {
    public StandingSop {
      if (sopId == null || sopId.isBlank() || version < 1)
        throw new IllegalArgumentException("岗位绑定需要 SOP 标识和正整数版本");
    }
  }

  record Position(
      String id, String displayName, String organizationId, Set<String> standingTaskSopIds,
      List<StandingSop> standingTaskSops) {
    public Position(String id, String displayName, String organizationId, Set<String> standingTaskSopIds) {
      this(id, displayName, organizationId, standingTaskSopIds, List.of());
    }

    public Position {
      standingTaskSopIds = Set.copyOf(standingTaskSopIds);
      standingTaskSops = List.copyOf(standingTaskSops);
    }
  }

  /** 半开区间 [effectiveFrom, effectiveUntil)，空的结束时间表示尚未结束。 */
  record Appointment(
      String personId,
      String organizationId,
      String positionId,
      Instant effectiveFrom,
      Instant effectiveUntil) {
    public boolean effectiveAt(Instant at) {
      return !at.isBefore(effectiveFrom) && (effectiveUntil == null || at.isBefore(effectiveUntil));
    }
  }

  Optional<Person> findPerson(String personId);

  Map<String, String> personNames(Collection<String> personIds);

  boolean unavailableForWork(String personId);

  default Optional<String> homeOrganizationOf(String personId) {
    return Optional.empty();
  }

  Optional<Organization> findOrganization(String organizationId);

  /** 仅解析业务调用方给出的部门编号。 */
  Map<String, String> organizationNames(Collection<String> organizationIds);

  Optional<Position> findPosition(String positionId);

  /** 传 null 取根组织。仅列出直接下级。 */
  List<Organization> childOrganizations(String parentOrganizationId);

  List<Position> positionsIn(String organizationId);

  List<Appointment> appointmentHistory(String personId);

  List<Appointment> appointmentsAt(String personId, Instant at);

  /** 仅返回指定部门当前可工作、有有效任职且匹配编号或姓名的人员。 */
  List<Person> workingPeopleIn(String organizationId, Instant at, String query);

  /** 按给定人员编号批量核对指定时点的任职与可工作状态，同时保留已离任人员的名称。 */
  Map<String, AssignmentPerson> assignmentPeople(String organizationId, Instant at, Collection<String> ids);
}
