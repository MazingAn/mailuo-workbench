package mailuo.workbench.platform.identity.application;

import mailuo.workbench.platform.identity.api.AccessDenied;
import static mailuo.workbench.platform.identity.api.ContentLabel.*;
import static mailuo.workbench.platform.identity.domain.ContentLabelGrant.SubjectType.*;
import static org.junit.jupiter.api.Assertions.*;

import com.mongodb.client.MongoClients;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import mailuo.workbench.platform.directory.adapter.out.mongo.MongoDirectory;
import mailuo.workbench.platform.directory.application.DirectoryEditor;
import mailuo.workbench.platform.identity.adapter.out.mongo.MongoContentLabelStore;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.ContentLabel;
import mailuo.workbench.platform.identity.api.AccessGrant;
import mailuo.workbench.platform.identity.domain.ContentLabelGrant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

class ContentLabelAccessTests {
  @Test
  void fixedCatalogHasThreeSeparatelyAuthorizableLeadLabels() {
    assertEquals(List.of("财务", "技术", "客户线索", "商务线索", "市场线索"),
        Arrays.stream(ContentLabel.values()).map(ContentLabel::displayName).toList());
    assertEquals(List.of("财务", "技术", "线索", "线索", "线索"),
        Arrays.stream(ContentLabel.values()).map(ContentLabel::groupName).toList());
    var supplied = new HashSet<>(Set.of(BUSINESS_LEAD));
    var grant = new ContentLabelGrant(PERSON, "emp", 0, supplied);
    supplied.add(CUSTOMER_LEAD);
    assertEquals(Set.of(BUSINESS_LEAD), grant.labels());
    supplied.add(null);
    assertThrows(IllegalArgumentException.class, () -> new ContentLabelGrant(PERSON, "emp", 0, supplied));
    assertThrows(IllegalArgumentException.class, () -> new ContentLabelGrant(PERSON, "emp", -1, Set.of()));
    assertThrows(IllegalArgumentException.class, () -> new ContentLabelGrant(PERSON, "emp", 0, null));
  }

  @Test
  @EnabledIfEnvironmentVariable(named = "MAILUO_DIRECTORY_TEST_MONGO", matches = ".+")
  void liveAppointmentsAndPersonalGrantsControlAllRequiredLabels() {
    var now = Instant.parse("2030-02-01T00:00:00Z");
    var clock = Clock.fixed(now, ZoneOffset.UTC);
    try (var client = MongoClients.create(System.getenv("MAILUO_DIRECTORY_TEST_MONGO"))) {
      var db = client.getDatabase("mailuo_qa_labels_" + UUID.randomUUID().toString().replace("-", ""));
      try {
        var directory = new MongoDirectory(db);
        var editor = new DirectoryEditor(directory, clock);
        var store = new MongoContentLabelStore(db);
        var labels = new ContentLabelAccess(store, new mailuo.workbench.bootstrap.wiring.DirectoryIdentityView(directory), new AccessControl(null, new mailuo.workbench.bootstrap.wiring.DirectoryIdentityView(directory), clock), clock);
        var admin = new Actor("admin", true);
        var emp = new Actor("emp", false, Set.of(), List.of());
        var departmentManager = new Actor("manager", false, Set.of("permissions.manage"),
            List.of(new Actor.Authority(Set.of("permissions.manage"), AccessGrant.Scope.DEPARTMENT, Set.of("a"))));
        editor.ensurePerson("emp", "员工");
        editor.ensurePerson("admin", "管理员");
        for (String id : List.of("a", "b", "closed", "future")) {
          editor.ensureOrganization(id, id, null);
          editor.ensurePosition("p" + id, id, id);
        }
        editor.appoint("emp", "pa", now.minusSeconds(1), null);
        editor.appoint("emp", "pb", now, null);
        editor.appoint("emp", "pclosed", now.minusSeconds(100), now);
        editor.appoint("emp", "pfuture", now.plusSeconds(1), null);
        labels.replace(admin, new ContentLabelGrant(DEPARTMENT, "a", 0, Set.of(FINANCE)));
        labels.replace(admin, new ContentLabelGrant(DEPARTMENT, "b", 0, Set.of(TECHNICAL)));
        labels.replace(admin, new ContentLabelGrant(DEPARTMENT, "closed", 0, Set.of(CUSTOMER_LEAD)));
        labels.replace(admin, new ContentLabelGrant(DEPARTMENT, "future", 0, Set.of(MARKET_LEAD)));
        var personal = new ContentLabelGrant(PERSON, "emp", 0, Set.of(BUSINESS_LEAD));
        assertEquals(0, labels.assignment(admin, PERSON, "emp").version());
        assertThrows(AccessDenied.class, () -> labels.replace(departmentManager, personal));
        assertThrows(AccessDenied.class, () -> labels.assignment(departmentManager, PERSON, "emp"));
        assertEquals(1, labels.replace(admin, personal).version());
        assertThrows(IllegalStateException.class, () -> labels.replace(admin, personal));
        assertEquals(Set.of(FINANCE, TECHNICAL, BUSINESS_LEAD), labels.effective(emp));
        assertTrue(labels.activeEmployee(emp));
        assertFalse(labels.activeEmployee(new Actor("other-company-employee")));
        assertTrue(labels.covers(emp, Set.of(FINANCE, BUSINESS_LEAD)));
        assertFalse(labels.covers(emp, Set.of(FINANCE, CUSTOMER_LEAD)));
        assertFalse(labels.covers(emp, Set.of()));
        assertFalse(labels.covers(admin, Set.of(FINANCE)));

        editor.endAppointment("emp", "pa", now.minusSeconds(1), now);
        assertFalse(labels.covers(emp, Set.of(FINANCE)));
        directory.startOffboarding("emp", now);
        assertFalse(labels.activeEmployee(emp));
        assertTrue(labels.effective(emp).isEmpty());
        directory.finishOffboarding("emp");
        assertFalse(labels.activeEmployee(emp));
        assertTrue(labels.effective(emp).isEmpty());

        assertThrows(IllegalStateException.class, () -> store.checkPersonDeletion("emp"));
        assertThrows(IllegalStateException.class, () -> store.checkOrganizationDeletion("a"));
        labels.replace(admin, new ContentLabelGrant(PERSON, "emp", 1, Set.of()));
        assertThrows(IllegalStateException.class,
            () -> labels.replace(admin, new ContentLabelGrant(PERSON, "emp", 1, Set.of(FINANCE))));
        store.checkPersonDeletion("emp");

        // 同名部门与个人的授权独立；撤空、删除、重建该编号后没有旧授权。
        editor.ensurePerson("a", "临时员工");
        labels.replace(admin, new ContentLabelGrant(PERSON, "a", 0, Set.of(TECHNICAL)));
        assertEquals(Set.of(TECHNICAL), labels.effective(new Actor("a")));
        labels.replace(admin, new ContentLabelGrant(PERSON, "a", 1, Set.of()));
        store.checkPersonDeletion("a");
        editor.deletePerson("a");
        assertThrows(IllegalArgumentException.class, () -> labels.assignment(admin, PERSON, "a"));
        editor.ensurePerson("a", "新员工");
        assertTrue(labels.effective(new Actor("a")).isEmpty());
        assertEquals(Set.of(FINANCE), labels.assignment(admin, DEPARTMENT, "a").labels());
      } finally {
        db.drop();
      }
    }
  }
}
