package mailuo.workbench.platform.identity.application;

import static org.junit.jupiter.api.Assertions.*;

import java.sql.DriverManager;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import mailuo.workbench.platform.identity.adapter.out.sql.SqlAccessStore;
import mailuo.workbench.platform.identity.api.*;
import mailuo.workbench.platform.identity.port.out.IdentityDirectory;
import mailuo.workbench.platform.persistence.api.RelationalDatabase;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named = "MAILUO_SQL_PASSWORD", matches = ".+")
class SqlAccessGrantReplayTests {
  private final String schema = "qa_grant_replay_" + UUID.randomUUID().toString().replace("-", "");
  private final String url = System.getenv("MAILUO_SQL_URL");
  private final String user = System.getenv().getOrDefault("MAILUO_SQL_USERNAME", "mailuo");
  private final String password = System.getenv("MAILUO_SQL_PASSWORD");
  private final Actor admin = new Actor("qa-issuer", true);
  private RelationalDatabase db;
  private AccessControl access;

  @BeforeEach void open() throws Exception {
    try (var c = DriverManager.getConnection(url, user, password); var q = c.createStatement()) {
      q.execute("create schema " + schema);
    }
    db = new RelationalDatabase(url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema, user, password);
    db.migrate();
    var directory = new IdentityDirectory() {
      public Optional<Person> findPerson(String id) { return Optional.of(new Person(id, id)); }
      public Optional<Organization> findOrganization(String id) { return Optional.of(new Organization(id, null)); }
      public Set<String> departmentsAt(String person, Instant at) { return Set.of(); }
      public boolean unavailableForWork(String id) { return false; }
    };
    access = new AccessControl(new SqlAccessStore(db), directory, Clock.systemUTC());
    access.saveRole(admin, new AccessRole("qa-role", "测试空角色", Set.of(), true, 0));
  }

  @AfterEach void close() throws Exception {
    if (db != null) db.close();
    try (var c = DriverManager.getConnection(url, user, password); var q = c.createStatement()) {
      q.execute("drop schema " + schema + " cascade");
    }
  }

  private AccessGrant input(Actor issuer) {
    return new AccessGrant(UUID.randomUUID(), "qa-person", "qa-role", AccessGrant.Scope.DEPARTMENT,
        Set.of("qa-org"), issuer.employeeId(), null);
  }

  @Test void twoLegacySubmissionsForAnEmptyRoleProduceOneCurrentGrant() {
    access.grant(admin, input(admin));
    access.grant(admin, input(admin));
    assertEquals(1, access.grants(admin, "qa-person").size());
  }

  @Test void legacyClientCanDeliberatelyRegrantAfterRevocation() {
    var old = access.grant(admin, input(admin));
    access.revoke(admin, old);
    assertTrue(access.grants(admin, "qa-person").isEmpty());
    var fresh = access.grant(admin, input(admin));
    assertNotEquals(old, fresh);
    assertEquals(fresh, access.grants(admin, "qa-person").getFirst().id());
  }

  @Test void concurrentRetriesAndDifferentAdministratorsShareOnlyTheCurrentGrant() throws Exception {
    var other = new Actor("qa-second-issuer", true);
    var request = UUID.randomUUID();
    try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
      Callable<UUID> first = () -> access.grant(admin, input(admin), request);
      Callable<UUID> second = () -> access.grant(other, input(other), request);
      var futures = workers.invokeAll(List.of(first, second, first, second, first));
      var id = futures.getFirst().get();
      for (var future : futures) assertEquals(id, future.get());
      assertEquals(1, access.grants(admin, "qa-person").size());
      assertEquals(2L, db.transaction(c -> {
        try (var q = c.createStatement(); var rows = q.executeQuery("select count(*) from auth_grant_requests")) {
          rows.next(); return rows.getLong(1);
        }
      }).longValue());
      var different = new AccessGrant(UUID.randomUUID(), "qa-other", "qa-role", AccessGrant.Scope.SELF, Set.of(), admin.employeeId(), null);
      assertThrows(IllegalStateException.class, () -> access.grant(admin, different, request));
      assertTrue(access.grants(admin, "qa-other").isEmpty());
      var outsider = new Actor("qa-person");
      assertThrows(AccessDenied.class, () -> access.grant(outsider, input(outsider), request));
      assertThrows(AccessDenied.class, () -> access.grant(admin, input(other), request));
      access.revoke(admin, id);
      assertThrows(IllegalStateException.class, () -> access.grant(other, input(other), request));
      assertThrows(IllegalStateException.class, () -> access.grant(admin, input(admin), request));
    }
  }

  @Test void revokedRequestCannotRestorePermissionEvenAfterAuthorizedFreshGrant() {
    access.saveRole(admin, new AccessRole("qa-role", "测试目录查询", Set.of("directory.read"), true, 1));
    var request = UUID.randomUUID();
    var target = new Actor("qa-person");
    var current = access.grant(admin, input(admin), request);
    assertTrue(access.permits(target, "directory.read", "qa-org", null));
    assertFalse(access.permits(target, "directory.read", "other-org", null));
    access.revoke(admin, current);
    assertThrows(IllegalStateException.class, () -> access.grant(admin, input(admin), request));
    assertFalse(access.permits(target, "directory.read", "qa-org", null));
    var next = UUID.randomUUID();
    var replacement = access.grant(admin, input(admin), next);
    assertNotEquals(current, replacement);
    assertThrows(IllegalStateException.class, () -> access.grant(admin, input(admin), request));
    assertEquals(replacement, access.grant(admin, input(admin), next));
    assertTrue(access.permits(target, "directory.read", "qa-org", null));
    access.revoke(admin, replacement);
    assertFalse(access.permits(target, "directory.read", "qa-org", null));
  }
}
