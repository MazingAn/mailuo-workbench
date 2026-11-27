package mailuo.workbench.bootstrap.http;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import mailuo.workbench.bootstrap.ops.DirectoryAdminOperations;
import mailuo.workbench.bootstrap.ops.EmployeeOffboarding;
import mailuo.workbench.bootstrap.ops.StandingSops;
import mailuo.workbench.bootstrap.ops.WorkstationDirectoryWriter;
import mailuo.workbench.platform.directory.api.DirectoryQuery.Appointment;
import mailuo.workbench.platform.directory.api.DirectoryQuery.Organization;
import mailuo.workbench.platform.directory.api.DirectoryQuery.Position;
import mailuo.workbench.platform.directory.api.DirectoryQuery.StandingSop;
import mailuo.workbench.platform.directory.application.EmployeeFields;
import mailuo.workbench.platform.directory.domain.EmployeeField;
import mailuo.workbench.platform.directory.domain.EmployeeProfile;
import mailuo.workbench.platform.directory.port.out.DirectoryAdminStore;
import mailuo.workbench.platform.directory.port.out.EmployeeFieldStore.Values;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.application.SessionAuthenticator;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.node.ObjectNode;

/** 目录和账号操作使用当前工作站会话的目录管理权限。 */
@RestController
@RequestMapping("/api/v1/admin")
public final class DirectoryAdminController {
  private static final String ADMIN = "mailuo.authorizedDirectoryAdministrator";
  private final SessionAuthenticator identity;
  private final DirectoryAdminOperations operations;
  private final DirectoryAdminStore directory;
  private final EmployeeOffboarding offboarding;
  private final StandingSops standingSops;
  private final EmployeeFields fields;
  private final WorkstationDirectoryWriter writer;
  private final mailuo.workbench.platform.identity.application.AccessControl access;
  private final mailuo.workbench.platform.directory.application.DirectoryAccess policy;

  public DirectoryAdminController(
      SessionAuthenticator identity,
      DirectoryAdminOperations operations,
      EmployeeOffboarding offboarding,
      StandingSops standingSops,
      EmployeeFields fields,
      WorkstationDirectoryWriter writer,
      mailuo.workbench.platform.identity.application.AccessControl access,
      DirectoryAdminStore directory) {
    this.identity = identity;
    this.operations = operations;
    this.offboarding = offboarding;
    this.standingSops = standingSops;
    this.directory = directory;
    this.fields = fields;
    this.writer = writer;
    this.access = access;
    this.policy =
        new mailuo.workbench.platform.directory.application.DirectoryAccess(directory, access);
  }

  public record Administrator(String employeeId, String displayName, boolean superAdmin) {}

  public record Id(String id) {}

  public record PersonId(String personId) {}

  public record PersonDetails(String id, String displayName, EmployeeProfileForm profile) {}

  public record ImportPerson(int line, String id, String displayName, EmployeeProfileForm profile) {}
  public record PeopleImport(List<ImportPerson> rows) {}
  public record ImportResult(int line, String id, String displayName, String status, String message) {}

  public record AccountDetails(
      String personId, String displayName, String username, EmployeeProfileForm profile) {}

  public record PersonView(
      String id, String displayName, String username, Boolean enabled, boolean superAdmin,
      EmployeeProfile profile, List<String> actions) {}

  public record OrganizationView(
      String id, String displayName, String parentOrganizationId, String responsibilities,
      String managerPersonId, String managerDisplayName, boolean managerAssigned,
      Boolean managerAvailable, List<String> actions) {}

  public record PositionView(
      String id, String displayName, String organizationId, Set<String> standingTaskSopIds,
      List<StandingSop> standingTaskSops, List<String> actions) {}

  public record DirectoryView(
      List<OrganizationView> organizations, List<PersonView> people,
      List<PositionView> positions, List<Appointment> appointments) {}

  public record Offboard(String personId, String planVersion, List<EmployeeOffboarding.Transfer> transfers) {}

  public record NewPosition(String id, String displayName, String organizationId) {}

  public record NewAccount(
      String personId,
      String username,
      String displayName,
      char[] password,
      EmployeeProfileForm profile) {
    @Override
    public String toString() {
      return "NewAccount[personId=" + personId + "]";
    }
  }

  public record PasswordReset(String personId, char[] password) {
    @Override
    public String toString() {
      return "PasswordReset[personId=" + personId + "]";
    }
  }

  public record AccountStatus(String personId, Boolean enabled) {}

  public record NewAppointment(
      String personId, String positionId, Instant effectiveFrom, Instant effectiveUntil) {}

  public record AppointmentKey(String personId, String positionId, Instant effectiveFrom) {}

  public record ReviseAppointment(
      String personId,
      String positionId,
      Instant effectiveFrom,
      String newPositionId,
      Instant newEffectiveFrom,
      Instant newEffectiveUntil) {}

  public record EndAppointment(
      String personId, String positionId, Instant effectiveFrom, Instant effectiveUntil) {}

  public record SopBinding(String positionId, String sopId, Integer version) {}

  private static final class Forbidden extends RuntimeException {}

  /** MVC 在本控制器的每个 handler 参数绑定、执行之前调用；不接受客户端提供的身份属性。 */
  @ModelAttribute
  void authorize(HttpServletRequest request, HttpServletResponse response) {
    response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
    var employee =
        identity.verifiedEmployee(
            BearerSessionToken.from(request.getHeader(HttpHeaders.AUTHORIZATION)));
    var actor = employee.actor();
    if (!canReadDirectory(actor) && !actor.hasPermission("accounts.manage"))
      throw new Forbidden();
    request.setAttribute("directory.actor", actor);
    request.setAttribute(
        ADMIN, new Administrator(actor.employeeId(), employee.displayName(), actor.superAdmin()));
  }

  private static boolean canReadDirectory(Actor actor) {
    return actor.hasPermission(Actor.MANAGE_DIRECTORY) || actor.hasPermission("directory.read");
  }

  private Actor actor() {
    var request =
        ((org.springframework.web.context.request.ServletRequestAttributes)
                org.springframework.web.context.request.RequestContextHolder
                    .currentRequestAttributes())
            .getRequest();
    return (Actor) request.getAttribute("directory.actor");
  }

  private void global(String action) {
    access.require(actor(), action, null, null);
  }

  private void person(String action, String id) {
    operations.requireOrdinaryPerson(id);
    policy.person(actor(), action, id);
  }

  private void appointment(String personId, String positionId) {
    operations.requireOrdinaryPerson(personId);
    policy.appointment(actor(), personId, positionId);
  }

  private void manageAccount(String id) {
    person("accounts.manage", id);
    if (actor().employeeId().equals(id))
      throw new IllegalStateException("请由其他管理员维护当前登录账号");
  }

  private void destination(
      mailuo.workbench.platform.directory.domain.EmployeeProfile profile, String personId) {
    if (profile != null)
      access.require(actor(), "directory.manage", profile.homeOrganizationId(), personId);
  }

  @GetMapping("/me")
  public Administrator me(@RequestAttribute(ADMIN) Administrator admin) {
    return admin;
  }

  @GetMapping("/directory")
  public DirectoryView directory() {
    var snapshot = operations.snapshot();
    var actor = actor();
    var people =
        snapshot.people().stream()
            .map(p -> viewPerson(actor, p))
            .filter(java.util.Objects::nonNull)
            .toList();
    var readablePeople =
        people.stream()
            .filter(p -> p.actions().contains("profile.read"))
            .collect(Collectors.toMap(PersonView::id, PersonView::displayName));
    var managerAvailability = new java.util.HashMap<String, Boolean>();
    return new DirectoryView(
        snapshot.organizations().stream()
            .map(org -> viewOrganization(actor, org, readablePeople, managerAvailability))
            .toList(),
        people,
        snapshot.positions().stream()
            .filter(p -> policy.visible(actor, p.organizationId(), null))
            .map(p -> viewPosition(actor, p))
            .toList(),
        snapshot.appointments().stream()
            .filter(
                a ->
                    readablePeople.containsKey(a.personId())
                        && policy.visible(actor, a.organizationId(), a.personId()))
            .toList());
  }

  private OrganizationView viewOrganization(
      Actor actor, Organization organization, Map<String, String> readablePeople,
      Map<String, Boolean> managerAvailability) {
    boolean readable = policy.visible(actor, organization.id(), null);
    boolean manageable = access.permits(actor, Actor.MANAGE_DIRECTORY, organization.id(), null);
    var actions = manageable
        ? List.of("organization.edit", "organization.delete", "organization.createChild", "position.create")
        : List.<String>of();
    var managerId = readable ? organization.managerPersonId() : null;
    var managerName = managerId == null ? null : readablePeople.get(managerId);
    var managerAvailable = managerName == null ? null : managerAvailability.computeIfAbsent(
        managerId, id -> !directory.unavailableForWork(id));
    return new OrganizationView(
        organization.id(), organization.displayName(), organization.parentOrganizationId(),
        readable ? organization.responsibilities() : null, managerName == null ? null : managerId,
        managerName, managerId != null, managerAvailable, actions);
  }

  private PositionView viewPosition(Actor actor, Position position) {
    boolean manageable = access.permits(actor, Actor.MANAGE_DIRECTORY, position.organizationId(), null);
    var actions = manageable ? List.of("position.edit", "position.delete") : List.<String>of();
    return new PositionView(
        position.id(), position.displayName(), position.organizationId(), position.standingTaskSopIds(),
        position.standingTaskSops(), actions);
  }

  private PersonView viewPerson(Actor actor, DirectoryAdminOperations.PersonEntry person) {
    var org = person.profile().homeOrganizationId();
    var id = person.id();
    boolean readable = policy.visible(actor, org, id);
    boolean editable = access.permits(actor, "directory.manage", org, id);
    boolean manageAccount = !person.superAdmin() && !actor.employeeId().equals(id)
        && access.permits(actor, "accounts.manage", org, id);
    if (!readable && !manageAccount) return null;

    var actions = new ArrayList<String>();
    if (readable) actions.add("profile.read");
    if (editable) actions.add("profile.edit");
    if (editable && !person.superAdmin() && !actor.employeeId().equals(id) && person.username() == null)
      actions.add("profile.delete");
    if (manageAccount) actions.add("account.manage");
    if (editable && manageAccount) actions.add("employee.offboard");
    return new PersonView(id, person.displayName(), person.username(), person.enabled(),
        person.superAdmin(), readable ? person.profile() : null, List.copyOf(actions));
  }

  @GetMapping("/people/fields")
  public java.util.List<EmployeeField> employeeFields() {
    if (!canReadDirectory(actor())) throw new Forbidden();
    return fields.definitions();
  }

  @PostMapping("/people/fields/save")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void saveField(@RequestBody EmployeeField definition) {
    global("directory.manage");
    writer.run(() -> fields.saveDefinition(definition));
  }

  @PostMapping("/people/fields/read")
  public Values readFields(@RequestBody PersonId subject) {
    person("directory.read", subject.personId());
    return fields.values(subject.personId());
  }

  public record FieldChanges(String personId, long version, Map<String, String> changes) {}

  @PostMapping("/people/fields/values")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void saveFields(@RequestBody FieldChanges body) {
    person("directory.manage", body.personId());
    writer.run(() -> fields.updateValues(body.personId(), body.version(), body.changes()));
  }

  @PostMapping("/organizations")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void createOrganization(@RequestBody ObjectNode body) {
    operations.createOrganization(actor(), policy, organization(body));
  }

  private static Organization organization(ObjectNode body) {
    return new Organization(
        organizationText(body, "id"), organizationText(body, "displayName"),
        organizationText(body, "parentOrganizationId"), organizationText(body, "responsibilities"),
        organizationText(body, "managerPersonId"));
  }

  private static String organizationText(ObjectNode body, String field) {
    var node = body.get(field);
    if (node == null || node.isNull()) return null;
    if (!node.isTextual()) throw new IllegalArgumentException("部门字段须为文本：" + field);
    return node.asText();
  }

  @PostMapping("/positions")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void createPosition(@RequestBody NewPosition body) {
    policy.organization(actor(), "directory.manage", body.organizationId());
    operations.createPosition(body.id(), body.displayName(), body.organizationId());
  }

  @PostMapping("/accounts")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void createAccount(@RequestBody NewAccount body) {
    var password = body.password();
    try {
      operations.requireOrdinaryPerson(body.personId());
      var existing = directory.findPerson(body.personId());
      var profile = EmployeeProfileForm.from(body.profile());
      if (existing.isPresent()) {
        manageAccount(body.personId());
        operations.createAccount(body.personId(), body.username(), existing.get().displayName(), password);
        return;
      }
      var org = profile == null ? null : profile.homeOrganizationId();
      access.require(actor(), "directory.manage", org, body.personId());
      access.require(actor(), "accounts.manage", org, body.personId());
      operations.createAccount(
          body.personId(), body.username(), body.displayName(), password, profile);
    } finally {
      if (password != null) Arrays.fill(password, '\0');
    }
  }

  @PostMapping("/accounts/status")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void changeStatus(@RequestBody AccountStatus body) {
    if (body.enabled() == null) throw new IllegalArgumentException("必须指定启用状态");
    manageAccount(body.personId());
    operations.setEnabled(body.personId(), body.enabled());
  }

  @PostMapping("/appointments")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void appoint(@RequestBody NewAppointment body) {
    appointment(body.personId(), body.positionId());
    operations.appoint(
        body.personId(), body.positionId(), body.effectiveFrom(), body.effectiveUntil());
  }

  @PostMapping("/appointments/end")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void endAppointment(@RequestBody EndAppointment body) {
    appointment(body.personId(), body.positionId());
    operations.end(body.personId(), body.positionId(), body.effectiveFrom(), body.effectiveUntil());
  }

  @PostMapping("/positions/sops/bind")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void bind(@RequestBody SopBinding body) {
    changeBinding(body, true);
  }

  @PostMapping("/positions/sops/unbind")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void unbind(@RequestBody SopBinding body) {
    changeBinding(body, false);
  }

  private void changeBinding(SopBinding body, boolean bind) {
    writer.run(() -> {
      policy.position(actor(), "directory.manage", body.positionId());
      if (body.version() == null) operations.changeSop(body.positionId(), body.sopId(), bind);
      else standingSops.changeBinding(body.positionId(),
          new mailuo.workbench.platform.directory.api.DirectoryQuery.StandingSop(body.sopId(), body.version()), bind);
    });
  }

  @PostMapping("/organizations/update")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void updateOrganization(@RequestBody ObjectNode body) {
    operations.updateOrganization(
        actor(), policy, organization(body), body.has("responsibilities"), body.has("managerPersonId"));
  }

  @PostMapping("/organizations/delete")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void deleteOrganization(@RequestBody Id b) {
    policy.organization(actor(), "directory.manage", b.id());
    operations.deleteOrganization(b.id());
  }

  @PostMapping("/positions/update")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void updatePosition(@RequestBody NewPosition b) {
    policy.position(actor(), "directory.manage", b.id());
    policy.organization(actor(), "directory.manage", b.organizationId());
    operations.updatePosition(b.id(), b.displayName(), b.organizationId());
  }

  @PostMapping("/positions/delete")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void deletePosition(@RequestBody Id b) {
    policy.position(actor(), "directory.manage", b.id());
    operations.deletePosition(b.id());
  }

  @PostMapping("/people")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void createPerson(@RequestBody PersonDetails b) {
    operations.requireOrdinaryPerson(b.id());
    access.require(
        actor(),
        "directory.manage",
        EmployeeProfileForm.from(b.profile()) == null
            ? null
            : EmployeeProfileForm.from(b.profile()).homeOrganizationId(),
        b.id());
    operations.createPerson(b.id(), b.displayName(), EmployeeProfileForm.from(b.profile()));
  }

  @PostMapping("/people/import/preview")
  public List<ImportResult> previewPeople(@RequestBody PeopleImport input) { return importPeople(input, false); }

  @PostMapping("/people/import")
  public List<ImportResult> commitPeople(@RequestBody PeopleImport input) { return importPeople(input, true); }

  private List<ImportResult> importPeople(PeopleImport input, boolean commit) {
    if (input == null || input.rows() == null || input.rows().isEmpty() || input.rows().size() > 100)
      throw new IllegalArgumentException("单批请提交 1 至 100 行员工档案，较大文件请分批导入");
    var current = actor();
    var ids = new java.util.HashMap<String, Integer>();
    for (var row : input.rows()) if (row != null && row.id() != null) ids.merge(row.id().strip(), 1, Integer::sum);
    var results = new java.util.ArrayList<ImportResult>();
    for (var row : input.rows()) {
      if (row == null) throw new IllegalArgumentException("导入行不能为空");
      String id = row.id() == null ? "" : row.id().strip();
      String name = row.displayName() == null ? "" : row.displayName().strip();
      String status;
      String message;
      try {
        if (row.line() < 1) throw new IllegalArgumentException("文件行号无效");
        if (ids.getOrDefault(id, 0) > 1) throw new IllegalArgumentException("本批员工编号重复，请修改后重新预检");
        boolean created = operations.importPerson(current, access, id, name, EmployeeProfileForm.from(row.profile()), commit);
        status = created ? (commit ? "IMPORTED" : "READY") : "EXISTS";
        message = created ? (commit ? "已建档" : "可导入") : "员工编号已存在，未覆盖现有资料";
      } catch (mailuo.workbench.platform.identity.api.AccessDenied denied) {
        status = "ERROR"; message = "无权在该部门建立此员工档案";
      } catch (IllegalArgumentException invalid) {
        status = "ERROR"; message = invalid.getMessage();
      }
      results.add(new ImportResult(row.line(), id, name, status, message));
    }
    return List.copyOf(results);
  }

  @PostMapping("/people/update")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void updatePerson(@RequestBody PersonDetails b) {
    person("directory.manage", b.id());
    destination(EmployeeProfileForm.from(b.profile()), b.id());
    operations.updatePerson(b.id(), b.displayName(), EmployeeProfileForm.from(b.profile()));
  }

  @PostMapping("/people/delete")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void deletePerson(@RequestBody Id b) {
    person("directory.manage", b.id());
    if (actor().employeeId().equals(b.id()))
      throw new IllegalStateException("不能删除当前员工档案");
    operations.deleteProfile(b.id());
  }

  @PostMapping("/accounts/update")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void updateAccount(@RequestBody AccountDetails b) {
    manageAccount(b.personId());
    if (b.displayName() == null && b.profile() == null) {
      operations.renameAccount(b.personId(), b.username());
      return;
    }
    // 旧客户端同时编辑两个对象时仍须拥有两项权限。
    person("directory.manage", b.personId());
    destination(EmployeeProfileForm.from(b.profile()), b.personId());
    operations.updateAccount(
        b.personId(), b.displayName(), b.username(), EmployeeProfileForm.from(b.profile()));
  }

  @PostMapping("/accounts/delete")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void deleteAccount(@RequestBody PersonId b) {
    manageAccount(b.personId());
    operations.deleteAccount(b.personId());
  }

  @PostMapping("/accounts/password")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void resetPassword(@RequestBody PasswordReset body) {
    char[] password = body.password();
    try {
      manageAccount(body.personId());
      operations.resetPassword(body.personId(), password);
    } finally {
      if (password != null) Arrays.fill(password, '\0');
    }
  }

  @PostMapping("/people/offboard/preview")
  public EmployeeOffboarding.Preview previewOffboarding(@RequestBody PersonId body) {
    operations.requireOrdinaryPerson(body.personId());
    return offboarding.preview(actor(), body.personId());
  }

  @PostMapping("/people/offboard")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void offboard(@RequestBody Offboard body) {
    operations.requireOrdinaryPerson(body.personId());
    offboarding.complete(actor(), body.personId(), body.planVersion(), body.transfers());
  }

  @PostMapping("/appointments/update")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void revise(
      @RequestAttribute(ADMIN) Administrator caller, @RequestBody ReviseAppointment b) {
    appointment(b.personId(), b.positionId());
    policy.position(actor(), "directory.manage", b.newPositionId());
    operations.revise(
        caller.employeeId(),
        b.personId(),
        b.positionId(),
        b.effectiveFrom(),
        b.newPositionId(),
        b.newEffectiveFrom(),
        b.newEffectiveUntil());
  }

  @PostMapping("/appointments/delete")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void revoke(@RequestAttribute(ADMIN) Administrator caller, @RequestBody AppointmentKey b) {
    appointment(b.personId(), b.positionId());
    operations.revoke(caller.employeeId(), b.personId(), b.positionId(), b.effectiveFrom());
  }

  @ExceptionHandler(Forbidden.class)
  ResponseEntity<Map<String, String>> forbidden() {
    return ResponseEntity.status(HttpStatus.FORBIDDEN)
        .body(Map.of("code", "DIRECTORY_ACCESS_REQUIRED", "message", "需要组织目录访问权限"));
  }

  @ExceptionHandler(HttpMessageNotReadableException.class)
  ResponseEntity<Map<String, String>> malformed() {
    return ResponseEntity.badRequest()
        .body(Map.of("code", "INVALID_INPUT", "message", "请检查字段类型及时间格式"));
  }

  @ExceptionHandler(IllegalArgumentException.class)
  ResponseEntity<Map<String, String>> invalid(IllegalArgumentException failure) {
    return ResponseEntity.badRequest()
        .body(Map.of("code", "INVALID_INPUT", "message", failure.getMessage()));
  }

  @ExceptionHandler(IllegalStateException.class)
  ResponseEntity<Map<String, String>> conflict(IllegalStateException failure) {
    return ResponseEntity.status(HttpStatus.CONFLICT)
        .body(Map.of("code", "DIRECTORY_CONFLICT", "message", failure.getMessage()));
  }
}
