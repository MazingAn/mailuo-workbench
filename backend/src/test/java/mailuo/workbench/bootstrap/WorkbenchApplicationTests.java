package mailuo.workbench.bootstrap;

import com.mongodb.ConnectionString;
import java.util.Map;
import mailuo.workbench.platform.directory.adapter.out.mongo.MongoDirectory;
import mailuo.workbench.platform.identity.adapter.out.mongo.MongoIdentityStore;
import mailuo.workbench.platform.identity.application.SessionAuthenticator;
import mailuo.workbench.platform.identity.application.SessionAuthenticator.IssuedSession;
import mailuo.workbench.platform.templates.application.OrganizationTemplates.Template;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"mailuo.admin.username=", "mailuo.admin.password="})
@TestPropertySource("classpath:application.properties.example")
class WorkbenchApplicationTests {

    @Test
    void healthReportsUp(@LocalServerPort int port,
            @Autowired mailuo.workbench.platform.identity.application.PermissionCatalog catalog) {
        var response = RestClient.create("http://127.0.0.1:" + port)
                .get()
                .uri("/actuator/health")
                .retrieve()
                .toEntity(HealthStatus.class);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals(new HealthStatus("UP"), response.getBody());
        var declared = catalog.modules().stream().flatMap(module -> module.permissions().stream())
                .map(mailuo.workbench.platform.identity.api.PermissionModule.Permission::code)
                .collect(java.util.stream.Collectors.toSet());
        assertTrue(declared.containsAll(catalog.actions()), "每项可授予动作都须由能力所属模块发布");
    }

    @Test
    void organizationTemplatesRequireAWorkstationSession(@LocalServerPort int port) {
        var status = RestClient.create("http://127.0.0.1:" + port)
                .get()
                .uri("/api/v1/templates/organizations")
                .exchange((request, response) -> response.getStatusCode());

        assertEquals(HttpStatus.UNAUTHORIZED, status);
    }

    @Test
    void administratorUsesPublishedOrganizationTemplate(
            @LocalServerPort int port, @Autowired ConnectionString database,
            @Autowired MongoDirectory directory, @Autowired MongoIdentityStore accounts,
            @Autowired SessionAuthenticator identity) {
        assumeTrue(database.getDatabase().matches("mailuo_health_qa_[a-f0-9]{32}"));
        String username = "org-template-qa";
        String password = "Qa-Organization-Template-42";
        directory.ensurePerson(username, "模板管理员");
        accounts.createSuperAdmin(identity.newAccount(username, username, password.toCharArray()));
        String managerId = "org-template-qa-manager";
        directory.ensurePerson(managerId, "部门负责人");

        var client = RestClient.create("http://127.0.0.1:" + port);
        var session = client.post().uri("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("username", username, "password", password))
                .retrieve().body(IssuedSession.class);
        var admin = client.mutate()
                .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + session.accessToken()).build();
        var people = admin.get().uri("/api/v1/admin/directory").retrieve().body(JsonNode.class).get("people");
        for (var person : people) assertTrue(!username.equals(person.get("id").asText()));
        assertEquals(HttpStatus.FORBIDDEN, admin.post().uri("/api/v1/admin/people/update")
                .contentType(MediaType.APPLICATION_JSON).body(Map.of("id", username, "displayName", "尝试改名"))
                .exchange((request, response) -> response.getStatusCode()));
        assertEquals(HttpStatus.FORBIDDEN, admin.post().uri("/api/v1/admin/accounts/delete")
                .contentType(MediaType.APPLICATION_JSON).body(Map.of("personId", username))
                .exchange((request, response) -> response.getStatusCode()));
        assertEquals(HttpStatus.FORBIDDEN, admin.post().uri("/api/v1/admin/appointments")
                .contentType(MediaType.APPLICATION_JSON).body(Map.of("personId", username, "positionId", "unused",
                        "effectiveFrom", "2026-11-19T00:00:00Z"))
                .exchange((request, response) -> response.getStatusCode()));
        var templates = admin.get().uri("/api/v1/templates/organizations").retrieve().body(Template[].class);
        var department = templates[0].departments().getFirst();
        String id = "org-template-qa-department";
        var create = Map.of("id", id, "displayName", department.displayName(),
                "responsibilities", department.responsibilities(), "managerPersonId", managerId);
        assertEquals(HttpStatus.NO_CONTENT, postOrganization(admin, "", create));
        assertEquals(HttpStatus.NO_CONTENT, postOrganization(admin, "", create));
        assertEquals(HttpStatus.NO_CONTENT, postOrganization(admin, "/update",
                Map.of("id", id, "displayName", "重命名部门")));

        var before = organization(admin, id);
        assertEquals("重命名部门", before.get("displayName").asText());
        assertEquals(department.responsibilities(), before.get("responsibilities").asText());
        assertEquals(managerId, before.get("managerPersonId").asText());
        assertEquals("部门负责人", before.get("managerDisplayName").asText());
        assertTrue(before.get("managerAvailable").asBoolean());

        assertEquals(HttpStatus.NO_CONTENT, postOrganization(admin, "/update", """
            {"id":"org-template-qa-department","displayName":"重命名部门",
             "responsibilities":null,"managerPersonId":null}
            """));
        var cleared = organization(admin, id);
        assertTrue(cleared.get("responsibilities").isNull());
        assertTrue(cleared.get("managerPersonId").isNull());
    }

    private static org.springframework.http.HttpStatusCode postOrganization(RestClient client, String suffix, Object body) {
        return client.post().uri("/api/v1/admin/organizations" + suffix)
                .contentType(MediaType.APPLICATION_JSON).body(body)
                .exchange((request, response) -> response.getStatusCode());
    }

    private static JsonNode organization(RestClient client, String id) {
        var snapshot = client.get().uri("/api/v1/admin/directory").retrieve().body(JsonNode.class);
        for (var department : snapshot.get("organizations"))
            if (id.equals(department.get("id").asText())) return department;
        throw new AssertionError("缺少测试部门 " + id);
    }

    private record HealthStatus(String status) {}
}
