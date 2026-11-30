package mailuo.workbench.business.entryfixture;

import static org.junit.jupiter.api.Assertions.*;

import com.mongodb.client.MongoDatabase;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import mailuo.workbench.bootstrap.WorkbenchApplication;
import mailuo.workbench.platform.directory.adapter.out.mongo.MongoDirectory;
import mailuo.workbench.platform.directory.api.DirectoryQuery.Position;
import mailuo.workbench.platform.directory.application.DirectoryEditor;
import mailuo.workbench.platform.identity.adapter.out.mongo.MongoIdentityStore;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.AccessDenied;
import mailuo.workbench.platform.identity.application.SessionAuthenticator;
import mailuo.workbench.platform.workflow.api.SopInputHandler;
import mailuo.workbench.platform.workflow.api.WorkUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

@SpringBootTest(classes = WorkbenchApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {"spring.profiles.active=sop-entry-fixture", "mailuo.admin.username=", "mailuo.admin.password="})
@TestPropertySource("classpath:application.properties.example")
@EnabledIfEnvironmentVariable(named = "MAILUO_DIRECTORY_TEST_MONGO", matches = ".+")
class SopEntryHttpTests {
  private static final String DATABASE = "mailuo_qa_entry_" + UUID.randomUUID().toString().replace("-", "");
  private static final String PASSWORD = "Qa-Input-Extension-42";

  @DynamicPropertySource static void isolatedCompany(DynamicPropertyRegistry properties) {
    var server = URI.create(System.getenv("MAILUO_DIRECTORY_TEST_MONGO"));
    var query = server.getRawQuery();
    properties.add("mailuo.mongodb.uri", () -> server.getScheme() + "://" + server.getRawAuthority() + "/" + DATABASE
        + (query == null ? "" : "?" + query));
  }

  @AfterAll static void cleanup(@Autowired MongoDatabase company) {
    assertEquals(DATABASE, company.getName());
    company.drop();
  }

  public record Form(String key, String department) {}

  /** 模块自行声明工作单元与入口，测试不显式导入或手动注册该类型。 */
  @SopInputHandler.Entry
  @Profile("sop-entry-fixture")
  public static class DepartmentEntry implements SopInputHandler.Json<Form> {
    private static final WorkUnit.Contract<Form> INPUT = new WorkUnit.Contract<>("fixture.department.v1", Form.class);
    @Bean WorkUnit<Form, Form> echoDepartment() {
      return WorkUnit.pure("fixture.echo", 1, "校验申请部门", INPUT, INPUT, input -> input);
    }
    @Override public WorkUnit.Contract<Form> contract() { return INPUT; }
    @Override public String requestKey(Form input) { return input.key(); }
    @Override public boolean canRunDirect(Actor actor) { return actor.superAdmin(); }
    @Override public boolean canRunAt(Actor actor, Position position) { return "desk".equals(position.id()); }
    @Override public void requireTarget(Actor actor, Position position, Form input) {
      if (position != null && !position.organizationId().equals(input.department())) throw new AccessDenied();
    }
  }

  @Test void discoveredModulePublishesBindsRunsAndRejectsStaleAdmission(@LocalServerPort int port,
      @Autowired MongoDirectory directory, @Autowired MongoIdentityStore accounts, @Autowired SessionAuthenticator identity) {
    var editor = new DirectoryEditor(directory, Clock.systemUTC());
    editor.ensureOrganization("office", "业务部", null);
    editor.ensurePosition("desk", "办理岗", "office");
    editor.ensurePerson("publisher", "发布员");
    editor.ensurePerson("employee", "经办人");
    editor.startAppointment("employee", "desk", Instant.EPOCH);
    accounts.createSuperAdmin(identity.newAccount("publisher", "publisher", PASSWORD.toCharArray()));
    accounts.createAccount(identity.newAccount("employee", "employee", PASSWORD.toCharArray()));
    var admin = login(port, "publisher");
    var employee = login(port, "employee");

    var versionPath = "/sops/qa-entry/versions/1";
    var sop = Map.of("name", "部门申请", "steps", List.of(Map.of("unitId", "fixture.echo", "version", 1)));
    assertEquals(HttpStatus.OK, admin.put().uri(versionPath).contentType(MediaType.APPLICATION_JSON).body(sop)
        .exchange((req, res) -> res.getStatusCode()));
    assertEquals(HttpStatus.NO_CONTENT, post(admin, "/admin/positions/sops/bind",
        Map.of("positionId", "desk", "sopId", "qa-entry", "version", 1)));
    var cards = employee.get().uri("/me/standing-tasks").retrieve().body(JsonNode.class);
    assertEquals(1, cards.size());
    var card = cards.get(0);
    assertTrue(card.get("canRun").asBoolean());
    assertEquals("fixture.department.v1", card.get("inputType").asText());
    var path = card.get("runPath").asText().substring("/api/v1".length());

    assertEquals(HttpStatus.FORBIDDEN, post(employee, versionPath + "/runs", new Form("direct", "office")));
    assertEquals(HttpStatus.OK, post(admin, versionPath + "/runs", new Form("admin", "office")));
    assertEquals(HttpStatus.FORBIDDEN, post(employee, path, new Form("wrong", "other")));
    var form = new Form("mine", "office");
    assertEquals(form, employee.post().uri(path).contentType(MediaType.APPLICATION_JSON).body(form)
        .retrieve().body(Form.class));
    editor.endAppointment("employee", "desk", Instant.EPOCH, Instant.now().minusSeconds(1));
    assertTrue(employee.get().uri("/me/standing-tasks").retrieve().body(JsonNode.class).isEmpty());
    assertEquals(HttpStatus.NOT_FOUND, post(employee, path, form));
  }

  private RestClient login(int port, String username) {
    var client = RestClient.create("http://127.0.0.1:" + port + "/api/v1");
    var session = client.post().uri("/auth/login").contentType(MediaType.APPLICATION_JSON)
        .body(Map.of("username", username, "password", PASSWORD)).retrieve().body(SessionAuthenticator.IssuedSession.class);
    return client.mutate().defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + session.accessToken()).build();
  }

  private HttpStatusCode post(RestClient client, String path, Object body) {
    return client.post().uri(path).contentType(MediaType.APPLICATION_JSON).body(body)
        .exchange((request, response) -> response.getStatusCode());
  }
}
