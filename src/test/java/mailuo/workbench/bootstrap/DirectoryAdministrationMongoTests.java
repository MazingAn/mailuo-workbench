package mailuo.workbench.bootstrap;

import static com.mongodb.client.model.Filters.eq;
import static org.junit.jupiter.api.Assertions.*;

import com.mongodb.ConnectionString;
import com.mongodb.client.MongoClients;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import mailuo.workbench.bootstrap.ops.DirectoryAdminOperations;
import mailuo.workbench.bootstrap.ops.WorkstationDirectoryWriter;
import mailuo.workbench.platform.directory.adapter.out.mongo.MongoDirectory;
import mailuo.workbench.platform.directory.api.DirectoryQuery.Organization;
import mailuo.workbench.platform.directory.application.DirectoryAccess;
import mailuo.workbench.platform.directory.domain.EmployeeProfile;
import mailuo.workbench.platform.directory.domain.EmployeeProfile.EmploymentStatus;
import mailuo.workbench.platform.directory.domain.EmployeeProfile.Gender;
import mailuo.workbench.platform.identity.adapter.out.mongo.MongoIdentityStore;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.InvalidSessionException;
import mailuo.workbench.platform.identity.application.AccessControl;
import mailuo.workbench.platform.identity.api.AccessDenied;
import mailuo.workbench.platform.identity.application.SessionAuthenticator;
import mailuo.workbench.platform.identity.api.AccessGrant.Scope;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/** 显式启用，仅写每次新建的随机 QA 库，不接触所给 URI 指向的库。 */
@EnabledIfEnvironmentVariable(named = "MAILUO_DIRECTORY_TEST_MONGO", matches = ".+")
class DirectoryAdministrationMongoTests {
  @Test
  void organizationDetailsPersistAndScopedEditsRespectParentAndManagerAccess() {
    var dbName = "mailuo_qa_directory_" + UUID.randomUUID().toString().replace("-", "");
    var clock = Clock.systemUTC();
    try (var client = MongoClients.create(System.getenv("MAILUO_DIRECTORY_TEST_MONGO"))) {
      var db = client.getDatabase(dbName);
      try {
        var directory = new MongoDirectory(db);
        var accounts = new MongoIdentityStore(db);
        var identity = new SessionAuthenticator(accounts, clock, new mailuo.workbench.bootstrap.wiring.DirectoryIdentityView(directory));
        var writer = new WorkstationDirectoryWriter(new ConnectionString("mongodb://localhost/" + dbName));
        var ops = new DirectoryAdminOperations(directory, accounts, identity, clock, writer, List.of());
        var policy = new DirectoryAccess(directory, new AccessControl(null, new mailuo.workbench.bootstrap.wiring.DirectoryIdentityView(directory), clock));
        var admin = new Actor("admin", true);
        var actions = Set.of(Actor.MANAGE_DIRECTORY);
        var scoped = new Actor("scoped", false, actions,
            List.of(new Actor.Authority(actions, Scope.DESCENDANTS, Set.of("inside"))));

        ops.createOrganization("root", "公司", null);
        ops.createOrganization("inside", "运营", "root");
        ops.createOrganization("outside", "商务", "root");
        assertEquals(new Organization("root", "公司", null), directory.findOrganization("root").orElseThrow());
        ops.createPerson("team-lead", "运营负责人", profile("inside", EmploymentStatus.ACTIVE));
        ops.createPerson("other-lead", "商务负责人", profile("outside", EmploymentStatus.ACTIVE));
        ops.createPerson("former", "已离职", profile("inside", EmploymentStatus.LEFT));

        var info = new Organization("delivery", "交付组", "inside", " 办理履约验收 ", "team-lead");
        ops.createOrganization(scoped, policy, info);
        ops.createOrganization(scoped, policy, info); // 重试使用同一编号。
        assertEquals(info, new MongoDirectory(db).findOrganization("delivery").orElseThrow());
        assertEquals(info, directory.childOrganizations("inside").getFirst());
        assertTrue(ops.snapshot().organizations().contains(info));
        assertThrows(IllegalStateException.class, () -> ops.deletePerson("team-lead"));

        assertThrows(IllegalArgumentException.class, () -> ops.createOrganization(admin, policy,
            new Organization("bad", "无效负责人", "inside", null, "missing")));
        assertThrows(IllegalArgumentException.class, () -> ops.createOrganization(scoped, policy,
            new Organization("bad", "无效负责人", "inside", null, "former")));
        assertThrows(AccessDenied.class, () -> ops.createOrganization(scoped, policy,
            new Organization("bad", "越权选负责人", "inside", null, "other-lead")));
        assertThrows(AccessDenied.class, () -> ops.createOrganization(scoped, policy,
            new Organization("bad", "越权加部门", "outside")));
        assertTrue(directory.findOrganization("bad").isEmpty());

        assertThrows(AccessDenied.class, () -> ops.updateOrganization(scoped, policy,
            new Organization("delivery", "越权移动", "outside"), false, false));
        assertThrows(AccessDenied.class, () -> ops.updateOrganization(scoped, policy,
            new Organization("delivery", "越权升到顶层", null), false, false));
        assertEquals(info, directory.findOrganization("delivery").orElseThrow());

        directory.startOffboarding("team-lead", clock.instant());
        directory.finishOffboarding("team-lead");
        ops.updateOrganization(scoped, policy,
            new Organization("inside", "运营中心", "root"), false, false);
        ops.updateOrganization(scoped, policy,
            new Organization("delivery", "履约组", "inside"), false, false);
        assertEquals(new Organization("delivery", "履约组", "inside", "办理履约验收", "team-lead"),
            directory.findOrganization("delivery").orElseThrow());

        ops.updateOrganization(scoped, policy,
            new Organization("delivery", "履约组", "inside", "", null), true, true);
        assertEquals(new Organization("delivery", "履约组", "inside"),
            directory.findOrganization("delivery").orElseThrow());
        ops.deletePerson("team-lead");
        assertTrue(directory.findPerson("team-lead").isEmpty());
      } finally {
        db.drop();
      }
    }
  }

  private static EmployeeProfile profile(String org, EmploymentStatus status) {
    return new EmployeeProfile(org, null, status, null, null, null, null, null, null);
  }

  @Test
  void humanProfileIsAnAdminOnlyRecordIndependentOfLoginAppointmentsAndOtherFields() {
    var dbName = "mailuo_qa_directory_" + UUID.randomUUID().toString().replace("-", "");
    var clock = Clock.systemUTC();
    try (var client = MongoClients.create(System.getenv("MAILUO_DIRECTORY_TEST_MONGO"))) {
      var db = client.getDatabase(dbName);
      try {
        var directory = new MongoDirectory(db);
        directory.initializeIndexes();
        var accounts = new MongoIdentityStore(db);
        var auth = new SessionAuthenticator(accounts, clock, new mailuo.workbench.bootstrap.wiring.DirectoryIdentityView(directory));
        var ops =
            new DirectoryAdminOperations(
                directory,
                accounts,
                auth,
                clock,
                new WorkstationDirectoryWriter(
                    new ConnectionString("mongodb://localhost/" + dbName)),
                List.of());
        var profile =
            new EmployeeProfile(
                "dept",
                Gender.FEMALE,
                EmploymentStatus.ON_LEAVE,
                " 021-12345678 ",
                "qa@example.test",
                LocalDate.parse("2020-02-29"),
                List.of("校验", " 校验 ", ""),
                List.of("导师"),
                " 人工记录 ");
        var password = "qa-only-profile1".toCharArray();
        ops.createOrganization("dept", "归属部门", null);
        ops.createPerson("emp", "员工"); // 兼容原有无 profile 子文档的记录。
        assertEquals(EmployeeProfile.EMPTY, ops.snapshot().people().getFirst().profile());
        ops.updatePerson("emp", "员工", profile);
        ops.createPerson("emp", "员工", profile);
        ops.createPerson("emp", "员工");
        assertThrows(
            IllegalStateException.class,
            () -> ops.createPerson("emp", "员工", EmployeeProfile.EMPTY));
        assertThrows(
            IllegalStateException.class,
            () -> ops.createAccount("emp", "qa", "员工", password, EmployeeProfile.EMPTY));
        assertTrue(accounts.accountSummary("emp").isEmpty());
        ops.createAccount("emp", "qa", "员工", password);
        var token = auth.login("qa", password).accessToken();
        assertTrue(auth.currentProfile(token).permissions().isEmpty());
        assertTrue(directory.appointmentsAt("emp", clock.instant()).isEmpty());
        assertThrows(IllegalStateException.class, () -> ops.deleteOrganization("dept"));

        var collection = db.getCollection("directory_people");
        var otherData = new Document("reportRef", "private-only");
        collection.updateOne(
            eq("_id", "emp"),
            new Document(
                "$set",
                new Document("profile.reserved", otherData)
                    .append("customFields", new Document("office", "B1"))
                    .append("privateExtension", otherData)));
        var badDept =
            new EmployeeProfile("unknown", null, null, null, null, null, null, null, null);
        assertThrows(
            IllegalArgumentException.class,
            () -> ops.updateAccount("emp", "改名", "new-login", badDept));
        assertEquals("员工", auth.currentProfile(token).displayName());
        assertEquals("qa", accounts.accountSummary("emp").orElseThrow().username());
        assertThrows(
            IllegalArgumentException.class,
            () -> ops.createAccount("new", "new", "新人", password, badDept));
        assertTrue(directory.findPerson("new").isEmpty());
        ops.updateAccount("emp", "新姓名", "qa");
        var saved = ops.snapshot().people().getFirst().profile();
        assertEquals(profile, saved);
        assertEquals(List.of("校验"), saved.specialties());
        assertEquals("021-12345678", saved.workPhone());
        assertEquals("人工记录", saved.notes());
        ops.updatePerson("emp", "新姓名", EmployeeProfile.EMPTY);
        var doc = collection.find(eq("_id", "emp")).first();
        assertEquals(otherData, doc.get("profile", Document.class).get("reserved"));
        assertEquals(otherData, doc.get("privateExtension"));
        assertEquals("B1", doc.get("customFields", Document.class).getString("office"));
        assertEquals(EmployeeProfile.EMPTY, ops.snapshot().people().getFirst().profile());
        ops.deleteOrganization("dept");
      } finally {
        db.drop();
      }
    }
  }

  @Test
  void historyIdentityAndConcurrentReferences() throws Exception {
    var target = System.getenv("MAILUO_DIRECTORY_TEST_MONGO");
    var dbName = "mailuo_qa_directory_" + UUID.randomUUID().toString().replace("-", "");
    var now = Instant.parse("2030-02-01T00:00:00Z");
    var clock = Clock.fixed(now, ZoneOffset.UTC);
    try (var client = MongoClients.create(target)) {
      var db = client.getDatabase(dbName);
      try {
        var directory = new MongoDirectory(db);
        var accounts = new MongoIdentityStore(db);
        var authenticator = new SessionAuthenticator(accounts, clock, new mailuo.workbench.bootstrap.wiring.DirectoryIdentityView(directory));
        var writer =
            new WorkstationDirectoryWriter(new ConnectionString("mongodb://localhost/" + dbName));
        var ops =
            new DirectoryAdminOperations(
                directory, accounts, authenticator, clock, writer, List.of());
        var secret = "qa-only-password1".toCharArray();
        ops.createOrganization("root", "总公司", null);
        ops.createOrganization("ops", "运营", "root");
        ops.createOrganization("qa", "质检", "ops");
        assertThrows(
            IllegalArgumentException.class, () -> ops.updateOrganization("root", "总公司", "qa"));
        assertThrows(IllegalStateException.class, () -> ops.deleteOrganization("ops"));
        ops.updateOrganization("qa", "质控", "root");
        ops.createPosition("checker", "检验岗", "ops");
        ops.createPosition("other", "复核岗", "qa");
        ops.changeSop("other", "review", true);
        assertThrows(IllegalStateException.class, () -> ops.deletePosition("other"));
        ops.changeSop("other", "review", false);
        ops.createPerson("alice", "小王");
        ops.createAccount("alice", "alice", "小王", secret);
        ops.createAccount("bob", "bob", "小李", secret);
        var beforeReset = authenticator.login("bob", secret).accessToken();
        char[] replacement = java.util.UUID.randomUUID().toString().toCharArray();
        ops.resetPassword("bob", replacement);
        assertThrows(InvalidSessionException.class, () -> authenticator.currentActor(beforeReset));
        assertThrows(InvalidSessionException.class, () -> authenticator.login("bob", secret));
        assertEquals(
            "bob",
            authenticator
                .currentActor(authenticator.login("bob", replacement).accessToken())
                .employeeId());
        var oldToken = authenticator.login("alice", secret).accessToken();
        assertThrows(
            IllegalStateException.class, () -> ops.updateAccount("alice", "不应保存", " BOB "));
        assertEquals("小王", authenticator.currentProfile(oldToken).displayName());
        ops.updateAccount("alice", "王某", " NEW-Alice ");
        assertThrows(InvalidSessionException.class, () -> authenticator.currentActor(oldToken));
        assertThrows(InvalidSessionException.class, () -> authenticator.login("alice", secret));
        var newer = authenticator.login("new-alice", secret).accessToken();

        var from = now.minusSeconds(10);
        var end = now.plusSeconds(5);
        ops.appoint("alice", "checker", end, null);
        ops.appoint("alice", "checker", from, end); // 允许在已有未来任职之前补登相邻历史。
        assertThrows(
            IllegalStateException.class,
            () -> ops.revise("admin", "alice", "checker", from, "checker", from, null));
        assertThrows(IllegalStateException.class, () -> ops.updatePosition("checker", "检验", "qa"));
        ops.revoke("admin", "alice", "checker", end);
        ops.revise("admin", "alice", "checker", from, "other", from, now);
        assertEquals("qa", directory.appointmentHistory("alice").getFirst().organizationId());
        ops.revoke("admin", "alice", "other", from);
        assertTrue(directory.appointmentHistory("alice").isEmpty());
        var written = db.getCollection("directory_people").find(eq("_id", "alice")).first();
        var audit = written.getList("appointmentRevisions", Document.class);
        assertEquals(3, audit.size());
        assertEquals("admin", audit.get(1).getString("actorId"));
        assertEquals(now, Instant.parse(audit.get(1).getString("recordedAt")));
        assertEquals("checker", audit.get(1).get("before", Document.class).getString("positionId"));
        assertEquals("other", audit.get(1).get("after", Document.class).getString("positionId"));
        ops.updatePosition("checker", "已调岗", "qa");
        assertThrows(IllegalStateException.class, () -> ops.deleteOrganization("ops"));
        assertThrows(IllegalStateException.class, () -> ops.deletePosition("checker"));
        assertThrows(IllegalStateException.class, () -> ops.deletePerson("alice"));
        assertEquals("王某", authenticator.currentProfile(newer).displayName());
        ops.deleteAccount("alice");
        assertThrows(InvalidSessionException.class, () -> authenticator.currentProfile(newer));
        ops.createAccount("alice", "new-alice", "王某", secret);
        assertThrows(InvalidSessionException.class, () -> authenticator.currentProfile(newer));
        ops.deletePerson("bob");
        assertTrue(directory.findPerson("bob").isEmpty());
        assertTrue(accounts.accountSummary("bob").isEmpty());

        ops.createPerson("admin", "管理员");
        accounts.createSuperAdmin(authenticator.newAccount("admin", "root", secret));
        assertThrows(IllegalStateException.class, () -> ops.setEnabled("admin", false));
        assertThrows(IllegalStateException.class, () -> ops.resetPassword("admin", replacement));
        assertThrows(IllegalStateException.class, () -> ops.updateAccount("admin", "任意", "wrong"));
        assertThrows(IllegalStateException.class, () -> ops.deleteAccount("admin"));
        assertThrows(IllegalStateException.class, () -> ops.deletePerson("admin"));
        ops.updateAccount("admin", "管理员新姓名", "root");
        assertEquals(
            "管理员新姓名",
            authenticator
                .currentProfile(authenticator.login("root", secret).accessToken())
                .displayName());

        // 两个工作站入口竞争同一部门：允许一方成功，不能留下无所属部门的岗位。
        var otherWriter =
            new DirectoryAdminOperations(
                directory,
                accounts,
                authenticator,
                clock,
                new WorkstationDirectoryWriter(
                    new ConnectionString("mongodb://localhost/" + dbName)),
                List.of());
        ops.createOrganization("race", "并发部门", null);
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
          var add =
              pool.submit(
                  () -> attempt(start, () -> ops.createPosition("raceJob", "并发岗位", "race")));
          var del = pool.submit(() -> attempt(start, () -> otherWriter.deleteOrganization("race")));
          start.countDown();
          assertNotEquals(add.get(), del.get());
        }
        assertEquals(
            directory.findOrganization("race").isPresent(),
            directory.findPosition("raceJob").isPresent());
      } finally {
        db.drop();
      }
    }
  }

  private static boolean attempt(CountDownLatch start, Runnable change)
      throws InterruptedException {
    start.await();
    try {
      change.run();
      return true;
    } catch (IllegalStateException | IllegalArgumentException expected) {
      return false;
    }
  }
}
