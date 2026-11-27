package mailuo.workbench.bootstrap.ops;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import mailuo.workbench.platform.directory.api.DirectoryQuery.*;
import mailuo.workbench.platform.directory.application.DirectoryAccess;
import mailuo.workbench.platform.directory.application.DirectoryEditor;
import mailuo.workbench.platform.directory.domain.EmployeeProfile;
import mailuo.workbench.platform.directory.port.out.DirectoryAdminStore;
import mailuo.workbench.platform.directory.api.DirectoryReferenceGuard;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.application.AccountMaintenance;
import mailuo.workbench.platform.identity.application.SessionAuthenticator;
import mailuo.workbench.platform.identity.port.out.AccountAdminStore;
import mailuo.workbench.platform.identity.port.out.AccountAdminStore.AccountSummary;
import org.springframework.stereotype.Component;

/** 工作站用例组合处：表单、已确认的导入和本机 CLI 共用同一目录写入口。 开户先建人员，删除先移除登录资格；意外中断也不留下可登录的无主账号。 */
@Component
public final class DirectoryAdminOperations {
  private final DirectoryAdminStore directory;
  private final DirectoryEditor editor;
  private final AccountMaintenance accountEditor;
  private final AccountAdminStore accounts;
  private final SessionAuthenticator identity;
  private final WorkstationDirectoryWriter writer;
  private final List<DirectoryReferenceGuard> referenceGuards;

  public DirectoryAdminOperations(
      DirectoryAdminStore directory,
      AccountAdminStore accounts,
      SessionAuthenticator identity,
      Clock clock,
      WorkstationDirectoryWriter writer,
      List<DirectoryReferenceGuard> referenceGuards) {
    this.directory = directory;
    this.editor = new DirectoryEditor(directory, clock);
    this.accountEditor = new AccountMaintenance(accounts);
    this.accounts = accounts;
    this.identity = identity;
    this.writer = writer;
    this.referenceGuards = List.copyOf(referenceGuards);
  }

  public record PersonEntry(
      String id,
      String displayName,
      String username,
      Boolean enabled,
      boolean superAdmin,
      EmployeeProfile profile) {}

  public record Snapshot(
      List<Organization> organizations,
      List<PersonEntry> people,
      List<Position> positions,
      List<Appointment> appointments) {}

  public Snapshot snapshot() {
    var protectedAdministrators = accounts.protectedAdministratorIds();
    var statuses = new HashMap<String, AccountSummary>();
    for (var a : accounts.accountSummaries()) statuses.put(a.personId(), a);
    var people = new ArrayList<PersonEntry>();
    var periods = new ArrayList<Appointment>();
    for (var history : directory.allPeopleWithHistory()) {
      var p = history.person();
      if (protectedAdministrators.contains(p.id())) continue;
      var a = statuses.get(p.id());
      people.add(
          new PersonEntry(
              p.id(),
              p.displayName(),
              a == null ? null : a.username(),
              a == null ? null : a.enabled(),
              a != null && a.superAdmin(),
              history.profile()));
      periods.addAll(history.appointments());
    }
    return new Snapshot(directory.allOrganizations(), people, directory.allPositions(), periods);
  }

  public void requireOrdinaryPerson(String id) {
    if (id != null && accounts.protectedAdministratorIds().contains(id))
      throw new mailuo.workbench.platform.identity.api.AccessDenied();
  }

  public void createOrganization(String id, String name, String parent) {
    writer.run(() -> editor.ensureOrganization(id, name, parent));
  }

  public void createOrganization(Actor actor, DirectoryAccess policy, Organization organization) {
    writer.run(() -> {
      policy.organization(actor, Actor.MANAGE_DIRECTORY, organization.parentOrganizationId());
      if (organization.managerPersonId() != null) {
        requireOrdinaryPerson(organization.managerPersonId());
        policy.person(actor, "directory.read", organization.managerPersonId());
      }
      editor.ensureOrganization(organization);
    });
  }

  public void updateOrganization(String id, String name, String parent) {
    writer.run(() -> {
      var previous = organization(id);
      editor.updateOrganization(
          new Organization(id, name, parent, previous.responsibilities(), previous.managerPersonId()),
          previous);
    });
  }

  public void updateOrganization(
      Actor actor, DirectoryAccess policy, Organization changes, boolean changeResponsibilities,
      boolean changeManager) {
    writer.run(() -> {
      policy.organization(actor, Actor.MANAGE_DIRECTORY, changes.id());
      var previous = organization(changes.id());
      if (!Objects.equals(previous.parentOrganizationId(), changes.parentOrganizationId()))
        policy.organization(actor, Actor.MANAGE_DIRECTORY, changes.parentOrganizationId());
      var managerId = changeManager ? changes.managerPersonId() : previous.managerPersonId();
      if (managerId != null && !managerId.equals(previous.managerPersonId())) {
        requireOrdinaryPerson(managerId);
        policy.person(actor, "directory.read", managerId);
      }
      editor.updateOrganization(new Organization(
          changes.id(), changes.displayName(), changes.parentOrganizationId(),
          changeResponsibilities ? changes.responsibilities() : previous.responsibilities(), managerId), previous);
    });
  }

  private Organization organization(String id) {
    return directory.findOrganization(DirectoryEditor.required(id))
        .orElseThrow(() -> new IllegalArgumentException("部门不存在"));
  }

  public void deleteOrganization(String id) {
    writer.run(
        () -> {
          DirectoryEditor.required(id);
          referenceGuards.forEach(guard -> guard.checkOrganizationDeletion(id));
          editor.deleteOrganization(id);
        });
  }

  public void createPosition(String id, String name, String org) {
    writer.run(() -> editor.ensurePosition(id, name, org));
  }

  public void updatePosition(String id, String name, String org) {
    writer.run(() -> {
      directory.findPosition(id).filter(position -> !position.organizationId().equals(org))
          .ifPresent(position -> referenceGuards.forEach(guard -> guard.checkPositionRelease(id)));
      editor.updatePosition(id, name, org);
    });
  }

  public void deletePosition(String id) {
    writer.run(() -> {
      referenceGuards.forEach(guard -> guard.checkPositionRelease(id));
      editor.deletePosition(id);
    });
  }

  public void createPerson(String id, String name) {
    createPerson(id, name, null);
  }

  public void createPerson(String id, String name, EmployeeProfile profile) {
    writer.run(() -> editor.ensurePerson(id, name, profile));
  }

  /** 批量建档逐行重验权限，在同一写边界内检查重复，绝不覆盖已有档案或开户。 */
  public boolean importPerson(Actor actor, mailuo.workbench.platform.identity.application.AccessControl access,
      String id, String name, EmployeeProfile profile, boolean commit) {
    return writer.call(() -> {
      requireOrdinaryPerson(id);
      access.require(actor, "directory.manage", profile == null ? null : profile.homeOrganizationId(), id);
      editor.validatePersonDetails(id, name, profile);
      if (directory.findPerson(id).isPresent()) return false;
      if (commit) editor.ensurePerson(id, name, profile);
      return true;
    });
  }

  public void updatePerson(String id, String name) {
    updatePerson(id, name, null);
  }

  public void updatePerson(String id, String name, EmployeeProfile profile) {
    writer.run(() -> {
      checkProfileChange(id, profile);
      editor.updatePerson(id, name, profile);
    });
  }

  public void createAccount(String id, String login, String name, char[] password) {
    createAccount(id, login, name, password, null);
  }

  public void createAccount(
      String id, String login, String name, char[] password, EmployeeProfile profile) {
    writer.run(
        () -> {
          if (directory.unavailableForWork(id)
              || (profile != null && profile.employmentStatus() == EmployeeProfile.EmploymentStatus.LEFT))
            throw new IllegalStateException("请先更新人员状态，再开通账号");
          var account = identity.newAccount(id, login, password);
          if (accounts.accountExists(id, account.username()))
            throw new IllegalStateException("该员工或登录名已有账号");
          editor.ensurePerson(id, name, profile); // 复用已有档案时不覆盖姓名或人工资料。
          accounts.createAccount(account);
        });
  }

  public void updateAccount(String id, String name, String login) {
    updateAccount(id, name, login, null);
  }

  public void updateAccount(String id, String name, String login, EmployeeProfile profile) {
    writer.run(
        () -> {
          checkProfileChange(id, profile);
          editor.validatePersonDetails(id, name, profile); // 无效归属不得导致登录名已被修改。
          if (directory.findPerson(id).isEmpty()) throw new IllegalArgumentException("人员不存在");
          accountEditor.rename(id, login); // 先裁决登录名冲突，避免失败时姓名已改变。
          editor.updatePerson(id, name, profile);
        });
  }

  public void setEnabled(String id, boolean enabled) {
    writer.run(() -> {
      if (enabled && directory.unavailableForWork(id))
        throw new IllegalStateException("请先处理离职并更新人员状态，再启用账号");
      accountEditor.setEnabled(id, enabled);
    });
  }

  public void renameAccount(String id, String login) {
    writer.run(() -> accountEditor.rename(id, login));
  }

  private void checkProfileChange(String id, EmployeeProfile profile) {
    if (directory.offboardingStartedAt(id).isPresent())
      throw new IllegalStateException("该员工正在办理离职，请先完成离职交接");
    if (profile != null && profile.employmentStatus() == EmployeeProfile.EmploymentStatus.LEFT
        && directory.findEmployeeProfile(id)
            .filter(p -> p.employmentStatus() == EmployeeProfile.EmploymentStatus.LEFT).isEmpty())
      throw new IllegalStateException("请在员工详情办理离职，以完成停号、任职结束和任务交接");
  }

  public void deleteAccount(String id) {
    writer.run(() -> accountEditor.delete(id));
  }

  public void resetPassword(String id, char[] password) {
    writer.run(() -> accountEditor.resetPassword(id, password));
  }

  public void deletePerson(String id) {
    deletePerson(id, true);
  }

  /** Web 档案操作保留登录身份所有权，须先由账号管理员删除登录账号。 */
  public void deleteProfile(String id) {
    deletePerson(id, false);
  }

  private void deletePerson(String id, boolean includeAccount) {
    writer.run(
        () -> {
          if (directory.offboardingStartedAt(id).isPresent())
            throw new IllegalStateException("该员工正在办理离职，请先完成离职交接");
          editor.checkDeletablePerson(id);
          referenceGuards.forEach(guard -> guard.checkPersonDeletion(id));
          if (accountEditor.account(id).isPresent()) {
            if (!includeAccount) throw new IllegalStateException("请先由账号管理员删除登录账号");
            accountEditor.delete(id);
          }
          editor.deletePerson(id);
        });
  }

  public void appoint(String id, String pos, Instant from) {
    appoint(id, pos, from, null);
  }

  public void appoint(String id, String pos, Instant from, Instant until) {
    writer.run(() -> editor.appoint(id, pos, from, until));
  }

  public void end(String id, String pos, Instant from, Instant until) {
    writer.run(() -> editor.endAppointment(id, pos, from, until));
  }

  public void revise(
      String actor,
      String id,
      String pos,
      Instant from,
      String nextPos,
      Instant nextFrom,
      Instant nextUntil) {
    writer.run(() -> editor.reviseAppointment(actor, id, pos, from, nextPos, nextFrom, nextUntil));
  }

  public void revoke(String actor, String id, String pos, Instant from) {
    writer.run(() -> editor.revokeAppointment(actor, id, pos, from));
  }

  public void changeSop(String pos, String sop, boolean bind) {
    writer.run(() -> editor.changeSop(pos, sop, bind));
  }
}
