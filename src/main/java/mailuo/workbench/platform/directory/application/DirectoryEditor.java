package mailuo.workbench.platform.directory.application;

import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import mailuo.workbench.platform.directory.api.DirectoryQuery.Appointment;
import mailuo.workbench.platform.directory.api.DirectoryQuery.Organization;
import mailuo.workbench.platform.directory.domain.AppointmentSchedule;
import mailuo.workbench.platform.directory.domain.EmployeeProfile;
import mailuo.workbench.platform.directory.port.out.DirectoryAdminStore;
import mailuo.workbench.platform.directory.port.out.DirectoryAdminStore.Revision;

/** 受信管理用例。跨聚合的引用检查与后续写入由工作站单写者边界串行执行。 */
public final class DirectoryEditor implements DirectoryMaintenance {
  private final DirectoryAdminStore store;
  private final Clock clock;

  public DirectoryEditor(DirectoryAdminStore store, Clock clock) {
    this.store = store;
    this.clock = clock;
  }

  public static String required(String value) {
    if (value == null || value.isBlank()) throw new IllegalArgumentException("目录标识与名称须有内容");
    return value;
  }

  public void ensureOrganization(String id, String name, String parent) {
    ensureOrganization(new Organization(id, name, parent));
  }

  public void ensureOrganization(Organization organization) {
    validateOrganization(organization);
    validateManager(organization.managerPersonId());
    store.ensureOrganization(organization);
  }

  public void updateOrganization(Organization organization, Organization previous) {
    validateOrganization(organization);
    if (!Objects.equals(organization.managerPersonId(), previous.managerPersonId()))
      validateManager(organization.managerPersonId());
    store.updateOrganization(organization);
  }

  private void validateOrganization(Organization organization) {
    required(organization.id());
    required(organization.displayName());
    validateParent(organization.id(), organization.parentOrganizationId());
  }

  private void validateManager(String personId) {
    if (personId != null && (store.findPerson(personId).isEmpty() || store.unavailableForWork(personId)))
      throw new IllegalArgumentException("请选择已建档且未离职的部门负责人");
  }

  private void validateParent(String id, String parent) {
    var visited = new HashSet<String>();
    visited.add(id);
    while (parent != null) {
      if (!visited.add(parent)) throw new IllegalArgumentException("上级部门不能是自身或下级部门");
      parent =
          store
              .findOrganization(required(parent))
              .orElseThrow(() -> new IllegalArgumentException("上级部门不存在"))
              .parentOrganizationId();
    }
  }

  public void deleteOrganization(String id) {
    required(id);
    if (!store.childOrganizations(id).isEmpty()) throw new IllegalStateException("部门还有下级部门，不能删除");
    if (!store.positionsIn(id).isEmpty()) throw new IllegalStateException("部门还有岗位，不能删除");
    if (store.hasHomeOrganization(id)) throw new IllegalStateException("部门有归属的员工档案，不能删除");
    if (store.hasOrganizationHistory(id)) throw new IllegalStateException("部门有任职或更正历史，不能删除");
    store.deleteOrganization(id);
  }

  public void ensurePosition(String id, String name, String org) {
    checkPosition(id, name, org);
    store.ensurePosition(id, name, org);
  }

  public void updatePosition(String id, String name, String org) {
    checkPosition(id, name, org);
    var prior = store.findPosition(id).orElseThrow(() -> new IllegalArgumentException("岗位不存在"));
    var now = clock.instant();
    if (!prior.organizationId().equals(org)
        && store.periodsForPosition(id).stream()
            .anyMatch(p -> p.effectiveUntil() == null || p.effectiveUntil().isAfter(now)))
      throw new IllegalStateException("岗位有当前或未来任职，不能调往其他部门");
    store.updatePosition(id, name, org);
  }

  private void checkPosition(String id, String name, String org) {
    required(id);
    required(name);
    if (store.findOrganization(required(org)).isEmpty())
      throw new IllegalArgumentException("所属部门不存在");
  }

  public void deletePosition(String id) {
    var pos =
        store.findPosition(required(id)).orElseThrow(() -> new IllegalArgumentException("岗位不存在"));
    if (!pos.standingTaskSopIds().isEmpty() || !pos.standingTaskSops().isEmpty())
      throw new IllegalStateException("岗位有常驻任务绑定，不能删除");
    if (store.hasPositionHistory(id)) throw new IllegalStateException("岗位有任职或更正历史，不能删除");
    store.deletePosition(id);
  }

  public void ensurePerson(String id, String name) {
    ensurePerson(id, name, null);
  }

  public void ensurePerson(String id, String name, EmployeeProfile profile) {
    validatePersonDetails(id, name, profile);
    store.ensurePerson(id, name, profile);
  }

  public void updatePerson(String id, String name, EmployeeProfile profile) {
    validatePersonDetails(id, name, profile);
    store.updatePerson(id, name, profile);
  }

  public void validatePersonDetails(String id, String name, EmployeeProfile profile) {
    required(id);
    required(name);
    if (profile != null
        && profile.homeOrganizationId() != null
        && store.findOrganization(profile.homeOrganizationId()).isEmpty())
      throw new IllegalArgumentException("归属部门不存在");
  }

  public void checkDeletablePerson(String id) {
    if (store.findPerson(required(id)).isEmpty()) throw new IllegalArgumentException("人员不存在");
    if (store.managesOrganization(id)) throw new IllegalStateException("该人员仍是部门负责人，请先调整部门负责人");
    if (store.hasPersonHistory(id)) throw new IllegalStateException("人员有任职或更正历史，不能删除；可停用或删除登录账号");
  }

  public void deletePerson(String id) {
    checkDeletablePerson(id);
    store.deletePerson(id);
  }

  public void changeSop(String positionId, String sopId, boolean bind) {
    var pos =
        store
            .findPosition(required(positionId))
            .orElseThrow(() -> new IllegalArgumentException("岗位不存在"));
    var changed = new HashSet<>(pos.standingTaskSopIds());
    if (bind) changed.add(required(sopId));
    else changed.remove(required(sopId));
    replaceStandingTaskSops(positionId, pos.standingTaskSopIds(), changed);
  }

  public void replaceStandingTaskSops(
      String positionId, Set<String> expected, Set<String> replacement) {
    store.replaceStandingTaskSops(positionId, expected, replacement);
  }

  public void startAppointment(String personId, String positionId, Instant from) {
    appoint(personId, positionId, from, null);
  }

  public void appoint(String personId, String positionId, Instant from, Instant until) {
    var pos =
        store
            .findPosition(required(positionId))
            .orElseThrow(() -> new IllegalArgumentException("岗位不存在"));
    var roster = store.roster(required(personId));
    var added = new Appointment(personId, pos.organizationId(), positionId, from, until);
    if (roster.periods().contains(added)) return;
    requireAvailableForAppointment(personId, until);
    store.saveRoster(roster, AppointmentSchedule.change(roster.periods(), null, added), null);
  }

  public void endAppointment(String personId, String positionId, Instant from, Instant until) {
    var roster = store.roster(required(personId));
    var before = period(roster, positionId, from);
    if (until == null) throw new IllegalArgumentException("缺少任职结束时间");
    if (until.equals(before.effectiveUntil())) return;
    if (before.effectiveUntil() != null) throw new IllegalStateException("任职已在另一时间结束");
    var after = new Appointment(personId, before.organizationId(), positionId, from, until);
    store.saveRoster(roster, AppointmentSchedule.change(roster.periods(), before, after), null);
  }

  public void reviseAppointment(
      String actor,
      String personId,
      String positionId,
      Instant from,
      String newPositionId,
      Instant newFrom,
      Instant newUntil) {
    var roster = store.roster(required(personId));
    var before = period(roster, positionId, from);
    var pos =
        store
            .findPosition(required(newPositionId))
            .orElseThrow(() -> new IllegalArgumentException("新岗位不存在"));
    // 只改时间时保留历史部门；不能把已调走的岗位作为原部门的有效/未来任职重新启用。
    var org = positionId.equals(newPositionId) ? before.organizationId() : pos.organizationId();
    if (!org.equals(pos.organizationId())
        && (newUntil == null || newUntil.isAfter(clock.instant())))
      throw new IllegalStateException("岗位已调往其他部门，不能恢复原部门的当前或未来任职");
    var after = new Appointment(personId, org, newPositionId, newFrom, newUntil);
    if (after.equals(before)) return;
    requireAvailableForAppointment(personId, newUntil);
    store.saveRoster(
        roster,
        AppointmentSchedule.change(roster.periods(), before, after),
        new Revision(required(actor), clock.instant(), before, after));
  }

  public void revokeAppointment(String actor, String personId, String positionId, Instant from) {
    var roster = store.roster(required(personId));
    var before = period(roster, positionId, from);
    store.saveRoster(
        roster,
        AppointmentSchedule.change(roster.periods(), before, null),
        new Revision(required(actor), clock.instant(), before, null));
  }

  private void requireAvailableForAppointment(String personId, Instant until) {
    if ((until == null || until.isAfter(clock.instant())) && store.unavailableForWork(personId))
      throw new IllegalStateException("正在办理离职或已离职的员工不能增加当前或未来任职");
  }

  private static Appointment period(
      DirectoryAdminStore.Roster roster, String positionId, Instant from) {
    required(positionId);
    if (from == null) throw new IllegalArgumentException("缺少任职开始时间");
    return roster.periods().stream()
        .filter(p -> p.positionId().equals(positionId) && p.effectiveFrom().equals(from))
        .findFirst()
        .orElseThrow(() -> new IllegalArgumentException("指定的任职记录不存在，请刷新"));
  }
}
