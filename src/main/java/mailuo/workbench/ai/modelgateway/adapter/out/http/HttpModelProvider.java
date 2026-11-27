package mailuo.workbench.ai.modelgateway.adapter.out.http;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import mailuo.workbench.ai.modelgateway.domain.ModelCatalog;
import mailuo.workbench.ai.modelgateway.domain.ModelRoute;
import mailuo.workbench.ai.modelgateway.port.out.ModelProvider;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

public final class HttpModelProvider implements ModelProvider {
  private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
      .followRedirects(HttpClient.Redirect.NEVER).build();
  private final JsonMapper json = JsonMapper.builder().build();
  private final ModelDiscovery discovery = new ModelDiscovery(http, json);

  @Override public List<Model> list(ModelCatalog.Provider provider, String key) { return discovery.list(provider, key); }

  @Override public JsonNode complete(ModelRoute route, JsonNode payload) throws IOException, InterruptedException {
    var request = HttpRequest.newBuilder(URI.create(route.baseUrl() + "/chat/completions"))
        .timeout(Duration.ofSeconds(90)).header("Content-Type", "application/json")
        .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(payload)));
    if (route.apiKey() != null && !route.apiKey().isEmpty()) request.header("Authorization", "Bearer " + route.apiKey());
    var response = http.send(request.build(), HttpResponse.BodyHandlers.ofInputStream());
    byte[] body;
    try (var stream = response.body()) { body = stream.readNBytes(2097153); }
    if (response.statusCode() != 200 || body.length > 2097152)
      throw new IllegalStateException("模型服务返回异常，请查看调用记录");
    return json.readTree(body);
  }
  @Override public JsonNode stream(ModelRoute route,JsonNode payload,java.util.function.Consumer<JsonNode> frames)throws IOException,InterruptedException{
    var request=HttpRequest.newBuilder(URI.create(route.baseUrl()+"/chat/completions")).timeout(Duration.ofSeconds(120))
        .header("Content-Type","application/json").header("Accept","text/event-stream")
        .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(payload)));
    if(route.apiKey()!=null&&!route.apiKey().isEmpty())request.header("Authorization","Bearer "+route.apiKey());
    var response=http.send(request.build(),HttpResponse.BodyHandlers.ofInputStream());
    try(var stream=response.body()){
      if(response.statusCode()!=200)throw new IOException("模型供应商拒绝流式请求");
      return ChatEventStream.read(stream,json,frames);
    }
  }
}
