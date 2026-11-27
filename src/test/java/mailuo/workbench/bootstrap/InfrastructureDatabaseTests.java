package mailuo.workbench.bootstrap;

import mailuo.workbench.platform.identity.api.AccessGrant;
import mailuo.workbench.platform.identity.api.AccessRole;
import static org.junit.jupiter.api.Assertions.*;

import com.mongodb.client.MongoClients;
import java.math.BigDecimal;
import java.sql.DriverManager;
import java.time.*;
import java.util.*;
import mailuo.workbench.ai.modelgateway.adapter.out.sql.SqlModelStore;
import mailuo.workbench.ai.modelgateway.domain.ModelRoute;
import mailuo.workbench.ai.modelgateway.port.out.ModelStore;
import mailuo.workbench.bootstrap.ops.StandingSops;
import mailuo.workbench.bootstrap.ops.SopRunInputs;
import mailuo.workbench.business.crm.adapter.in.CustomerCreationEntry;
import mailuo.workbench.business.crm.adapter.out.mongo.MongoCustomers;
import mailuo.workbench.business.crm.api.CustomerDirectory;
import mailuo.workbench.business.crm.application.CrmCustomers;
import mailuo.workbench.business.crm.application.CustomerCreationUnit;
import mailuo.workbench.business.workforce.adapter.out.mongo.MongoCommercialStaff;
import mailuo.workbench.business.workforce.api.CommercialStaff.Capability;
import mailuo.workbench.business.workforce.application.CommercialWorkforce;
import mailuo.workbench.platform.audit.adapter.out.sql.SqlOperationAudit;
import mailuo.workbench.platform.directory.adapter.out.mongo.MongoDirectory;
import mailuo.workbench.platform.directory.adapter.out.mongo.MongoReferences;
import mailuo.workbench.platform.directory.api.DirectoryQuery.StandingSop;
import mailuo.workbench.platform.directory.application.DirectoryEditor;
import mailuo.workbench.platform.directory.application.ReferenceData;
import mailuo.workbench.platform.directory.api.Classification;
import mailuo.workbench.business.crm.api.CustomerCard;
import mailuo.workbench.platform.identity.adapter.out.sql.SqlAccessStore;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.application.AccessControl;
import mailuo.workbench.platform.identity.api.AccessDenied;
import mailuo.workbench.platform.identity.domain.*;
import mailuo.workbench.platform.persistence.api.RelationalDatabase;
import mailuo.workbench.platform.workflow.api.WorkUnit;
import mailuo.workbench.platform.workflow.adapter.out.mongo.MongoComponentDefinitions;
import mailuo.workbench.platform.workflow.adapter.out.mongo.MongoSopDefinitions;
import mailuo.workbench.platform.workflow.api.SopDefinition;
import mailuo.workbench.platform.workflow.application.SequentialWorkflows;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/** 在独立 PostgreSQL schema 和随机 Mongo 库中验证存储一致性、权限撤销与额度预占。 */
@EnabledIfEnvironmentVariable(named = "MAILUO_SQL_PASSWORD", matches = ".+")
@EnabledIfEnvironmentVariable(named = "MAILUO_DIRECTORY_TEST_MONGO", matches = ".+")
class InfrastructureDatabaseTests {
  @Test
  void authorizationAuditAndQuotaAreDurableAndConditional() throws Exception {
    String suffix = UUID.randomUUID().toString().replace("-", "");
    String schema = "qa_infra_" + suffix;
    String database = "mailuo_qa_infra_" + suffix;
    String url = System.getenv("MAILUO_SQL_URL");
    String user = System.getenv().getOrDefault("MAILUO_SQL_USERNAME", "mailuo");
    String password = System.getenv("MAILUO_SQL_PASSWORD");
    try (var connection = DriverManager.getConnection(url, user, password);
        var setup = connection.createStatement()) {
      setup.execute("create schema " + schema);
      try (var mongo = MongoClients.create(System.getenv("MAILUO_DIRECTORY_TEST_MONGO"))) {
        var db =
            new RelationalDatabase(
                url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema, user, password);
        db.migrate();
        var directory = new MongoDirectory(mongo.getDatabase(database));
        directory.ensureOrganization("a", "运营", null);
        directory.ensureOrganization("child", "子部门", "a");
        directory.ensureOrganization("b", "财务", null);
        directory.ensurePerson("alice", "甲");
        var store = new SqlAccessStore(db);
        var access = new AccessControl(store, new mailuo.workbench.bootstrap.wiring.DirectoryIdentityView(directory), Clock.systemUTC());
        var admin = new Actor("admin", true);
        var employee = new Actor("alice");
        access.saveRole(admin, new AccessRole("team", "部门角色", Set.of("directory.read"), true, 0));
        var grant =
            new AccessGrant(
                UUID.randomUUID(),
                "alice",
                "team",
                AccessGrant.Scope.DESCENDANTS,
                Set.of("a"),
                "admin",
                null);
        access.grant(admin, grant);
        assertTrue(access.permits(employee, "directory.read", "child", "other"));
        assertFalse(access.permits(employee, "directory.read", "b", "other"));
        assertFalse(access.permits(employee, "accounts.manage", "child", "other"));
        assertTrue(access.resolve(employee).permissions().contains("directory.read"));
        access.revoke(admin, grant.id());
        assertFalse(access.permits(employee, "directory.read", "a", "alice"));
        assertTrue(access.resolve(employee).permissions().isEmpty());
        assertThrows(
            AccessDenied.class,
            () -> access.saveRole(employee, new AccessRole("bad", "bad", Set.of(), true, 0)));
        var current = store.roles().getFirst();
        access.saveRole(
            admin,
            new AccessRole(
                current.id(), current.name(), current.permissions(), false, current.version()));
        assertThrows(IllegalStateException.class, () -> store.saveRole(current));

        var company = mongo.getDatabase(database);
        var clock = Clock.systemUTC();
        var categories = new MongoReferences(company);
        var positions = new CommercialWorkforce(directory, categories, access, new MongoCommercialStaff(company), clock);
        var references = new ReferenceData(categories, access, actor -> !positions.readableOrganizations(actor).isEmpty());
        var customerStore = new MongoCustomers(company);
        var linked = new HashSet<String>();
        var customers = new CrmCustomers(customerStore, directory, categories::isCategoryEnabled, positions,
            linked::contains, clock);
        references.saveClassification(admin, new Classification("key", "分类", true, 0));
        var ca = new CustomerCard("ca", "客户甲", "a", "key", null, null, null, null, true, 0);
        var cb = new CustomerCard("cb", "客户乙", "b", "key", null, null, null, null, true, 0);
        directory.ensurePerson("admin", "管理员");
        assertThrows(AccessDenied.class, () -> customers.create(admin, ca));
        var editor = new DirectoryEditor(directory, clock);
        for (String org : List.of("a", "b")) {
          var position = "customer-post-" + org;
          directory.ensurePosition(position, "客户维护", org);
          positions.configure(admin, position, 0, Set.of(Capability.CUSTOMER_MAINTAINER));
          editor.appoint("admin", position, Instant.EPOCH, null);
        }
        // 旧文档没有 deletedAt，也可能存在客户主档之外的扩展资料。
        var rows = company.getCollection("directory_customers");
        rows.insertOne(new Document("_id", "ca").append("name", ca.name()).append("organizationId", "a")
            .append("categoryId", "key").append("enabled", true).append("version", 1L).append("extension", "保留"));
        var unit = CustomerCreationUnit.create(customers);
        assertEquals(1, unit.execute(new WorkUnit.Context(admin, "fixture", 1), cb).version());
        access.saveRole(
            admin,
            new AccessRole(
                "clients", "客户角色", Set.of("customers.read", "customers.manage"), true, 0));
        access.grant(
            admin,
            new AccessGrant(
                UUID.randomUUID(),
                "alice",
                "clients",
                AccessGrant.Scope.DEPARTMENT,
                Set.of("a"),
                "admin",
                null));
        var reader = access.resolve(employee);
        assertEquals(List.of("ca"), customers.allReadable(reader).stream().map(CustomerCard::id).toList());
        assertEquals(1, references.classifications(reader).size());
        assertThrows(CustomerDirectory.Missing.class, () -> customers.requireReadable(reader, "cb"));
        assertThrows(AccessDenied.class, () -> customers.update(reader, "ca", customers.requireReadable(reader, "ca")));
        assertThrows(AccessDenied.class,
            () -> unit.execute(new WorkUnit.Context(reader, "fixture", 1), cb));
        editor.appoint("alice", "customer-post-a", Instant.EPOCH, null);
        var components = new MongoComponentDefinitions(company);
        components.register(CustomerCreationUnit.component());
        var workflows = new SequentialWorkflows(List.of(unit), components::find);
        var definitions = new MongoSopDefinitions(company);
        var component = CustomerCreationUnit.component();
        var customSop = new SopDefinition("qa-customer", 1, "客户建档验收", List.of(
            new SopDefinition.Step(component.id(), component.version(), SopDefinition.Kind.COMPONENT)));
        definitions.register(customSop);
        var cards = new StandingSops(directory, definitions, workflows,
            new SopRunInputs(List.of(new CustomerCreationEntry(positions))), clock);
        var binding = new StandingSop(customSop.id(), customSop.version());
        cards.changeBinding("customer-post-a", binding, true);
        assertTrue(cards.forEmployee(reader).getFirst().canRun());
        assertEquals("a", cards.currentDefinition(reader, "customer-post-a", binding).orElseThrow().organizationId());
        positions.configure(admin, "customer-post-a", 1, Set.of());
        assertFalse(cards.forEmployee(reader).getFirst().canRun());
        assertThrows(AccessDenied.class, () -> cards.currentDefinition(reader, "customer-post-a", binding));
        positions.configure(admin, "customer-post-a", 2, Set.of(Capability.CUSTOMER_MAINTAINER));
        assertThrows(
            AccessDenied.class,
            () ->
                customers.update(reader, "ca", new CustomerCard("ca", "客户甲", "b", "key", null, null, null, null, true, 1)));
        references.saveClassification(admin, new Classification("key", "分类", false, 1));
        var change = new CustomerCard("ca", "客户甲", "a", "key", null, "10000", null, null, true, 1);
        assertEquals(2, customers.update(reader, "ca", change).version());
        assertEquals("保留", rows.find(new Document("_id", "ca")).first().getString("extension"));
        assertThrows(IllegalStateException.class, () -> customers.update(reader, "ca", change));
        assertThrows(IllegalArgumentException.class, () -> customers.create(reader,
            new CustomerCard("cc", "新分类测试", "a", "key", null, null, null, null, true, 0)));
        assertTrue(customers.search(admin, "客户", 0, 1).hasMore());
        assertFalse(customers.search(admin, "客户", 1, 1).hasMore());
        assertEquals(List.of(), customers.search(admin, ".*", 0, 10).items());
        assertEquals("ca", customers.search(reader, "CA", 0, 1).items().getFirst().id());
        linked.add("ca");
        assertThrows(IllegalStateException.class, () -> customers.delete(admin, "ca", 2));
        assertThrows(IllegalStateException.class, () -> customers.update(admin, "ca",
            new CustomerCard("ca", "客户甲", "b", "key", null, "10000", null, null, true, 2)));
        linked.clear();
        assertThrows(IllegalStateException.class, () -> customers.delete(admin, "ca", 1));
        customers.delete(reader, "ca", 2);
        assertEquals(List.of(), customers.allReadable(reader));
        assertThrows(CustomerDirectory.Missing.class, () -> customers.requireReadable(admin, "ca"));
        assertThrows(IllegalStateException.class, () -> customerStore.update(change));
        assertDoesNotThrow(() -> customerStore.checkOrganizationDeletion("a"));
        assertThrows(IllegalStateException.class, () -> customerStore.checkOrganizationDeletion("b"));
        assertThrows(IllegalStateException.class, () -> customers.create(admin,
            new CustomerCard("ca", "编号不能复用", "a", null, null, null, null, null, true, 0)));

        var fields =
            new mailuo.workbench.platform.directory.application.EmployeeFields(
                new mailuo.workbench.platform.directory.adapter.out.mongo.MongoEmployeeFields(
                    mongo.getDatabase(database)));
        fields.saveDefinition(
            new mailuo.workbench.platform.directory.domain.EmployeeField(
                "level",
                "等级",
                mailuo.workbench.platform.directory.domain.EmployeeField.Kind.CHOICE,
                List.of("A", "B"),
                true,
                0));
        fields.updateValues("alice", 0, Map.of("level", "B"));
        assertThrows(
            IllegalStateException.class,
            () ->
                fields.saveDefinition(
                    new mailuo.workbench.platform.directory.domain.EmployeeField(
                        "level",
                        "等级",
                        mailuo.workbench.platform.directory.domain.EmployeeField.Kind.CHOICE,
                        List.of("A"),
                        true,
                        1)));
        assertThrows(
            IllegalStateException.class,
            () -> fields.updateValues("alice", 0, Map.of("level", "A")));
        assertEquals("B", fields.values("alice").entries().get("level"));

        var audit = new SqlOperationAudit(db);
        UUID operation = UUID.randomUUID();
        audit.start(
            operation, "alice", "POST", "/fixture", "row-1", "{\"version\":1}", "{}", "127.0.0.1");
        assertEquals(
            "STARTED",
            audit.search("alice", "row-1", null, null, null, 0, 10).getFirst().outcome());
        audit.finish(operation, "alice", 403, "{\"version\":1}");
        var row =
            audit
                .search("alice", null, "/fixture", Instant.now().minusSeconds(5), null, 0, 10)
                .getFirst();
        assertEquals(403, row.result());
        assertEquals("REJECTED", row.outcome());
        assertNotNull(row.completedAt());
        assertEquals(operation, audit.byId(operation).orElseThrow().id());

        String master = Base64.getEncoder().encodeToString(new byte[32]);
        var models = new SqlModelStore(db, master);
        var route =
            new ModelRoute(
                "local",
                "本机",
                "http://127.0.0.1:19999/v1",
                "fixture",
                "fixture-key",
                true,
                0,
                BigDecimal.ONE,
                BigDecimal.TEN,
                "CNY",
                10);
        models.save(route);
        var saved = models.routes().getFirst();
        assertEquals("fixture-key", saved.apiKey());
        assertEquals("", saved.redacted().apiKey());
        models.allow(new ModelStore.Allowance("alice", "local", 100, true));
        var call = models.reserve("alice", saved, 60, false);
        assertThrows(IllegalStateException.class, () -> models.reserve("alice", saved, 60, false));
        models.finish(call, 10, 5, true, "SUCCEEDED", null, saved);
        assertNotNull(models.reserve("alice", saved, 60, false));
        var totals = models.usage("alice", 1).getFirst();
        assertEquals(2L, totals.get("calls"));
        assertEquals(10L, totals.get("inputTokens"));
        assertEquals(1L, totals.get("unreportedCalls"));
        var withoutPrice = models.reserve("alice", saved, 10, false);
        models.finish(withoutPrice, 4, 1, true, "SUCCEEDED", null, saved, false);
        var withUnpricedUsage = models.usage("alice", 1).getFirst();
        assertEquals(14L, withUnpricedUsage.get("inputTokens"));
        assertEquals(6L, withUnpricedUsage.get("outputTokens"));
        assertEquals(1L, withUnpricedUsage.get("unpricedCalls"));
        assertEquals(totals.get("configuredCost"), withUnpricedUsage.get("configuredCost"));
        models.allow(new ModelStore.Allowance("alice", "local", 100, false));
        assertThrows(AccessDenied.class, () -> models.reserve("alice", saved, 1, false));
        assertThrows(
            IllegalArgumentException.class,
            () ->
                new ModelRoute(
                    "bad",
                    "坏地址",
                    "http://169.254.169.254/",
                    "x",
                    "",
                    true,
                    0,
                    BigDecimal.ZERO,
                    BigDecimal.ZERO,
                    "CNY",
                    10));
      } finally {
        try (var mongo = MongoClients.create(System.getenv("MAILUO_DIRECTORY_TEST_MONGO"))) {
          mongo.getDatabase(database).drop();
        }
        setup.execute("drop schema " + schema + " cascade");
      }
    }
  }
}
