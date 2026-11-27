package mailuo.workbench.bootstrap.http;

import static org.junit.jupiter.api.Assertions.*;
import com.mongodb.ConnectionString;
import com.mongodb.client.MongoClients;
import java.time.Clock;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import mailuo.workbench.bootstrap.ops.*;
import mailuo.workbench.platform.directory.adapter.out.mongo.MongoDirectory;
import mailuo.workbench.platform.identity.adapter.out.mongo.MongoIdentityStore;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.application.*;
import mailuo.workbench.platform.identity.api.AccessGrant.Scope;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@EnabledIfEnvironmentVariable(named = "MAILUO_DIRECTORY_TEST_MONGO", matches = ".+")
class EmployeeImportMongoTests {
  private DirectoryAdminController.ImportPerson row(int line, String id, String org, String date) {
    return new DirectoryAdminController.ImportPerson(line, id, "员工" + line,
        new EmployeeProfileForm(org, "UNSPECIFIED", "ACTIVE", null, null, date, List.of(), List.of(), null));
  }
  @Test void previewCommitAndRetryRespectScopedAuthorityAndNeverOpenAccountsOrOverwrite() throws Exception {
    String name = "mailuo_qa_import_" + UUID.randomUUID().toString().replace("-", "");
    try (var client = MongoClients.create(System.getenv("MAILUO_DIRECTORY_TEST_MONGO"))) {
      var db = client.getDatabase(name);
      try {
        var directory = new MongoDirectory(db); var accounts = new MongoIdentityStore(db);
        var clock = Clock.systemUTC(); var identity = new SessionAuthenticator(accounts, clock, new mailuo.workbench.bootstrap.wiring.DirectoryIdentityView(directory));
        var writer = new WorkstationDirectoryWriter(new ConnectionString("mongodb://localhost/" + name));
        var ops = new DirectoryAdminOperations(directory, accounts, identity, clock, writer, List.of());
        var access = new AccessControl(null, new mailuo.workbench.bootstrap.wiring.DirectoryIdentityView(directory), clock);
        var controller = new DirectoryAdminController(identity, ops, null, null, null, writer, access, directory);
        ops.createOrganization("inside", "商务", null); ops.createOrganization("outside", "财务", null);
        ops.createPerson("existing", "原姓名");
        ops.createPerson("admin", "运维账号");
        accounts.createSuperAdmin(identity.newAccount("admin", "admin", "OnlyForIsolatedTest123!".toCharArray()));
        var actions = Set.of("directory.manage");
        var request = new MockHttpServletRequest();
        request.setAttribute("directory.actor", new Actor("scoped", false, actions,
            List.of(new Actor.Authority(actions, Scope.DEPARTMENT, Set.of("inside")))));
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        var batch = new DirectoryAdminController.PeopleImport(List.of(row(2,"ML-001","inside","2026-01-01"),
            row(3,"ML-002","outside",null), row(4,"existing","inside",null), row(5,"bad","inside","2026-02-30"),
            row(6,"admin","inside",null), row(7,"duplicate","inside",null), row(8,"duplicate","inside",null)));
        var preview = controller.previewPeople(batch);
        assertEquals(List.of("READY","ERROR","EXISTS","ERROR","ERROR","ERROR","ERROR"), preview.stream().map(DirectoryAdminController.ImportResult::status).toList());
        assertTrue(directory.findPerson("ML-001").isEmpty());
        request.setAttribute("directory.actor", new Actor("reader", false, Set.of(), List.of()));
        assertTrue(controller.commitPeople(new DirectoryAdminController.PeopleImport(List.of(batch.rows().getFirst()))).stream().allMatch(r -> r.status().equals("ERROR")));
        assertTrue(directory.findPerson("ML-001").isEmpty());
        request.setAttribute("directory.actor", new Actor("scoped", false, actions,
            List.of(new Actor.Authority(actions, Scope.DEPARTMENT, Set.of("inside")))));
        assertEquals("IMPORTED", controller.commitPeople(batch).getFirst().status());
        assertEquals("EXISTS", controller.commitPeople(batch).getFirst().status());
        assertEquals("原姓名", directory.findPerson("existing").orElseThrow().displayName());
        assertTrue(directory.findPerson("ML-002").isEmpty());
        assertTrue(accounts.accountSummary("ML-001").isEmpty());
        assertTrue(directory.allPeopleWithHistory().stream().filter(p -> p.person().id().equals("ML-001")).findFirst().orElseThrow().appointments().isEmpty());
        var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(controller).build();
        var token = identity.login("admin", "OnlyForIsolatedTest123!".toCharArray()).accessToken();
        var json = tools.jackson.databind.json.JsonMapper.builder().build();
        byte[] body = json.writeValueAsBytes(new DirectoryAdminController.PeopleImport(List.of(row(2,"HTTP-001","inside","2026-01-01"))));
        for (String path : List.of("/api/v1/admin/people/import/preview", "/api/v1/admin/people/import")) {
          var response = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path)
              .header("Authorization", "Bearer " + token).contentType("application/json").content(body)).andReturn().getResponse();
          assertEquals(200, response.getStatus(), response.getContentAsString());
          assertEquals(path.endsWith("preview") ? "READY" : "IMPORTED", json.readTree(response.getContentAsByteArray()).get(0).path("status").asText());
        }
        assertTrue(directory.findPerson("HTTP-001").isPresent());
      } finally { RequestContextHolder.resetRequestAttributes(); db.drop(); }
    }
  }
}
