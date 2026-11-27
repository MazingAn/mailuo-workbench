package mailuo.workbench.bootstrap.wiring;

import static org.junit.jupiter.api.Assertions.*;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import mailuo.workbench.ai.modelgateway.application.ModelGateway;
import mailuo.workbench.ai.modelgateway.domain.ModelCatalog;
import mailuo.workbench.ai.modelgateway.domain.ModelRoute;
import mailuo.workbench.ai.modelgateway.port.out.ModelStore;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.application.AccessControl;
import mailuo.workbench.platform.identity.api.AccessDenied;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class ModelCatalogTests {
  private static final Actor ADMIN = new Actor("admin", true);
  private static final JsonMapper JSON = JsonMapper.builder().build();
  private final Store store = new Store();

  @Test
  void settingsExposeSupplierNamesWithoutEndpointsOrPresetOptions() {
    var catalog = new InfrastructureConfiguration().modelCatalog(new ClassPathResource("models/company-model-providers.json"));
    var gateway = gateway(catalog);
    var initial = gateway.settings(ADMIN);
    assertEquals(List.of("deepseek", "glm", "qwen", "kimi", "doubao"),
        initial.providers().stream().map(ModelGateway.ProviderOption::id).toList());
    assertFalse(JSON.writeValueAsString(initial).contains("deepseek-flash"));
    assertFalse(JSON.writeValueAsString(initial).contains("https://"));
    assertThrows(JacksonException.class, () -> JSON.readValue("""
        {"providerId":"deepseek","modelId":"deepseek-flash","apiKey":"synthetic-key","enabled":true,"version":0,
        "baseUrl":"https://example.test"}
        """, ModelGateway.Selection.class));

    var employee = new Actor("not-admin", false, java.util.Set.of(), List.of());
    assertThrows(AccessDenied.class, () -> gateway.settings(employee));
    assertThrows(AccessDenied.class, () -> gateway.discoverModels(employee,
        new ModelGateway.DiscoveryRequest("deepseek", "synthetic-key")));
  }

  @Test
  void forwardsTheChosenModelWithItsConfiguredOptionsAndRequiresAKeyAfterTheEndpointChanges() throws Exception {
    var received = new AtomicReference<JsonNode>();
    var auth = new AtomicReference<String>();
    var listRequests = new AtomicInteger();
    var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/v1/models", exchange -> {
      listRequests.incrementAndGet();
      if (!"Bearer loopback-key".equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
        reply(exchange, 401, "untrusted upstream error with credential");
        return;
      }
      reply(exchange, 200, """
          {"data":[{"id":"test-model"},{"id":"new-text-model","name":"实时新模型","max_output_tokens":2048},
                   {"id":"vector-only","domain":"Embedding"}]}
          """);
    });
    server.createContext("/v1/chat/completions", exchange -> {
      auth.set(exchange.getRequestHeaders().getFirst("Authorization"));
      received.set(JSON.readTree(exchange.getRequestBody()));
      reply(exchange, 200, """
          {"choices":[{"message":{"role":"assistant","content":"测试通过"},"finish_reason":"stop"}],
           "usage":{"prompt_tokens":5,"completion_tokens":2}}
          """);
    });
    server.start();
    try {
      String endpoint = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
      var gateway = gateway(testCatalog(endpoint));
      var invalidKey = assertThrows(IllegalArgumentException.class, () ->
          gateway.discoverModels(ADMIN, new ModelGateway.DiscoveryRequest("test", "wrong-key")));
      assertTrue(invalidKey.getMessage().contains("未接受此 API 密钥"));
      assertFalse(invalidKey.getMessage().contains("untrusted"));
      assertEquals(List.of("test-model", "new-text-model"), gateway.discoverModels(ADMIN,
          new ModelGateway.DiscoveryRequest("test", "loopback-key")).stream().map(ModelGateway.Option::id).toList());
      assertThrows(IllegalArgumentException.class, () -> gateway.saveSubscription(ADMIN,
          new ModelGateway.Selection("test", "missing-model", "loopback-key", true, 0L)));
      gateway.saveSubscription(ADMIN, new ModelGateway.Selection("test", "test-model", "loopback-key", true, 0L));
      assertFalse(JSON.writeValueAsString(gateway.settings(ADMIN)).contains("loopback-key"));
      assertEquals("", gateway.routes(ADMIN).getFirst().apiKey());
      gateway.complete(ADMIN, JSON.readTree("""
          {"model":"catalog-test","max_tokens":100,"messages":[
            {"role":"assistant","content":"上一轮","reasoning_content":"fixture previous reasoning"},
            {"role":"user","content":"核对"}]}
          """));
      var request = received.get();
      assertEquals("test-model", request.path("model").asText());
      assertEquals("low", request.path("reasoning_effort").asText());
      assertEquals(100, request.path("max_completion_tokens").asInt());
      assertFalse(request.has("thinking"));
      assertEquals("fixture previous reasoning", request.path("messages").get(0).path("reasoning_content").asText());
      assertEquals("Bearer loopback-key", auth.get());
      assertTrue(store.hasPrice);
      var visionModel = gateway.documentVisionModel(ADMIN).orElseThrow();
      gateway.transcribeDocumentPage(ADMIN, visionModel, "视觉复核", "第2页", new byte[]{1, 2, 3});
      var blocks = received.get().path("messages").get(1).path("content");
      assertEquals("image_url", blocks.get(1).path("type").asText());
      assertEquals("data:image/jpeg;base64,AQID", blocks.get(1).at("/image_url/url").asText());
      assertThrows(IllegalArgumentException.class, () -> gateway.complete(ADMIN, JSON.readTree("""
          {"model":"catalog-test","messages":[{"role":"user","content":[{"type":"image_url"}]}]}
          """)));

      gateway.selectDefault(ADMIN, "catalog-test");
      assertEquals("new-text-model", gateway.discoverModels(ADMIN,
          new ModelGateway.DiscoveryRequest("test", null)).get(1).id());
      gateway.saveSubscription(ADMIN, new ModelGateway.Selection("test", "new-text-model", null, true, 1L));
      var restarted = gateway(testCatalog(endpoint));
      assertEquals("catalog-test", restarted.defaultModel(ADMIN).id());
      assertEquals("实时新模型", restarted.settings(ADMIN).routes().getFirst().modelName());
      assertEquals(2048, restarted.routes(ADMIN).getFirst().maxOutput());
      restarted.complete(ADMIN, JSON.readTree("""
          {"model":"catalog-test","messages":[{"role":"user","content":"核对新模型"}]}
          """));
      assertEquals("new-text-model", received.get().path("model").asText());
      assertFalse(store.hasPrice);
      int requestsBeforeToggle = listRequests.get();
      restarted.saveSubscription(ADMIN, new ModelGateway.Selection("test", "new-text-model", null, false, 2L));
      assertEquals(requestsBeforeToggle, listRequests.get());

      var reconfigured = gateway(testCatalog("https://example.test/v1"));
      assertTrue(reconfigured.settings(ADMIN).routes().getFirst().needsKey());
      assertTrue(reconfigured.routes(ADMIN).isEmpty());
      assertThrows(IllegalArgumentException.class, () -> reconfigured.saveSubscription(ADMIN,
          new ModelGateway.Selection("test", "new-text-model", null, true, 3L)));
    } finally {
      server.stop(0);
    }
  }

  @Test
  void readsTheDashscopeDirectoryThroughTheLastPage() throws Exception {
    var requests = new AtomicInteger();
    var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/api/v1/models", exchange -> {
      int page = requests.incrementAndGet();
      if (!exchange.getRequestURI().getQuery().startsWith("page_no=" + page + "&")) {
        reply(exchange, 400, "{}");
        return;
      }
      reply(exchange, 200, """
          {"success":true,"output":{"total":2,"page_no":%d,"models":[{"model":"qwen-live-%d"}]}}
          """.formatted(page, page));
    });
    server.start();
    try {
      String url = "http://127.0.0.1:" + server.getAddress().getPort();
      var provider = new ModelCatalog.Provider("qwen", "百炼", url + "/compatible-mode/v1", "CNY",
          null, url + "/api/v1/models", ModelCatalog.DiscoveryFormat.DASHSCOPE);
      var gateway = gateway(new ModelCatalog(List.of(provider)));
      var result = gateway.discoverModels(ADMIN, new ModelGateway.DiscoveryRequest("qwen", "synthetic-key"));
      assertEquals(List.of("qwen-live-1", "qwen-live-2"), result.stream().map(ModelGateway.Option::id).toList());
      assertEquals(2, requests.get());
    } finally {
      server.stop(0);
    }
  }

  private static void reply(HttpExchange exchange, int status, String body) throws IOException {
    byte[] content = body.getBytes(StandardCharsets.UTF_8);
    exchange.sendResponseHeaders(status, content.length);
    try (var output = exchange.getResponseBody()) { output.write(content); }
  }

  private ModelGateway gateway(ModelCatalog catalog) {
    return new ModelGateway(store, null, new AccessControl(null, null, Clock.systemUTC()), null, catalog, new mailuo.workbench.ai.modelgateway.adapter.out.http.HttpModelProvider());
  }

  private static ModelCatalog testCatalog(String endpoint) {
    return new ModelCatalog(List.of(new ModelCatalog.Provider("test", "测试供应商", endpoint, "CNY",
        List.of(new ModelCatalog.Model("test-model", "测试模型", BigDecimal.ONE, BigDecimal.ONE, 1024,
            ModelCatalog.Thinking.LOW_EFFORT_ONLY, true, true)), null, null)));
  }

  private static final class Store implements ModelStore {
    private final Map<String, ModelRoute> routes = new LinkedHashMap<>();
    private String defaultRoute;
    private boolean hasPrice;
    @Override public List<ModelRoute> routes() { return List.copyOf(routes.values()); }
    @Override public void save(ModelRoute route) {
      var previous = routes.get(route.id());
      String key = route.apiKey() == null && previous != null ? previous.apiKey() : route.apiKey();
      routes.put(route.id(), new ModelRoute(route.id(), route.name(), route.baseUrl(), route.model(), key,
          route.enabled(), route.version() + 1, route.inputPrice(), route.outputPrice(), route.currency(), route.maxOutput()));
    }
    @Override public Optional<String> defaultRoute() { return Optional.ofNullable(defaultRoute); }
    @Override public void selectDefault(String id) { defaultRoute = id; }
    @Override public List<Allowance> allowances(String id) { return List.of(); }
    @Override public void allow(Allowance allowance) { throw new UnsupportedOperationException(); }
    @Override public UUID reserve(String id, ModelRoute route, long tokens, boolean admin) { return UUID.randomUUID(); }
    @Override public void finish(UUID id, long in, long out, boolean reported, String state, String error, ModelRoute route) {}
    @Override public void finish(UUID id, long in, long out, boolean reported, String state, String error,
                                 ModelRoute route, boolean hasPrice) { this.hasPrice = hasPrice; }
    @Override public List<Map<String, Object>> usage(String person, int days) { return List.of(); }
  }
}
