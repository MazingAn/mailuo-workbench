package mailuo.workbench.platform.directory.application;

import mailuo.workbench.platform.directory.api.DirectoryReferenceGuard;
import java.time.*;
import java.util.*;
import mailuo.workbench.platform.directory.api.DirectoryQuery;
import mailuo.workbench.platform.directory.domain.EmployeeAssessment;
import mailuo.workbench.platform.directory.port.out.*;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.ResourceAccess;

public final class Assessments implements DirectoryReferenceGuard {
  private final AssessmentStore store;
  private final DirectoryQuery directory;
  private final ResourceAccess access;
  private final Clock clock;

  public Assessments(
      AssessmentStore store, DirectoryQuery directory, ResourceAccess access, Clock clock) {
    this.store = store;
    this.directory = directory;
    this.access = access;
    this.clock = clock;
  }

  public List<EmployeeAssessment> read(Actor actor, String person) {
    if (!actor.employeeId().equals(person)) access.require(actor, "assessment.manage", null, null);
    return store.forPerson(person);
  }

  public void record(
      Actor actor,
      String person,
      String instrument,
      String version,
      Instant assessedAt,
      String result,
      String report,
      String consent) {
    access.require(actor, "assessment.manage", null, null);
    if (directory.findPerson(person).isEmpty()) throw new IllegalArgumentException("员工不存在");
    if (assessedAt != null && assessedAt.isAfter(clock.instant()))
      throw new IllegalArgumentException("测评时间不能在未来");
    store.record(
        new EmployeeAssessment(
            UUID.randomUUID(),
            person,
            instrument,
            version,
            assessedAt,
            result,
            report,
            consent,
            actor.employeeId(),
            clock.instant()));
  }

  public void checkPersonDeletion(String id) {
    if (!store.forPerson(id).isEmpty()) throw new IllegalStateException("员工有测评记录，请保留档案并调整人员状态");
  }

  public void checkOrganizationDeletion(String id) {}
}
