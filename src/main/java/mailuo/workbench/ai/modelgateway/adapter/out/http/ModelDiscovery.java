package mailuo.workbench.ai.modelgateway.adapter.out.http;

import java.io.IOException;
import mailuo.workbench.ai.modelgateway.port.out.ModelProvider.Model;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import mailuo.workbench.ai.modelgateway.domain.ModelCatalog;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Reads the supplier's authenticated model list for the company's text gateway. */
final class ModelDiscovery {
  private static final Duration TIMEOUT = Duration.ofSeconds(30);
  private static final int PAGE_SIZE = 50;
  private static final int MAX_PAGES = 100;
  private static final long MAX_BODY = 4_194_304;
  private final HttpClient http;
  private final JsonMapper json;



  ModelDiscovery(HttpClient http, JsonMapper json) {
    this.http = http;
    this.json = json;
  }

  List<Model> list(ModelCatalog.Provider provider, String key) {
    boolean dashscope = provider.discoveryFormat() == ModelCatalog.DiscoveryFormat.DASHSCOPE;
    var models = new LinkedHashMap<String, Model>();
    long deadline = System.nanoTime() + TIMEOUT.toNanos();
    long processed = 0;
    for (int page = 1; page <= MAX_PAGES; page++) {
      String url = provider.modelsUrl();
      if (dashscope)
        url += "?page_no=" + page + "&page_size=" + PAGE_SIZE + "&capabilities=TG&capabilities=Reasoning";
      var body = get(provider.name(), url, key, deadline);
      var output = body.path("output");
      var entries = dashscope ? output.path("models") : body.path("data");
      if (!entries.isArray() || (dashscope && !body.path("success").asBoolean()))
        throw invalidResponse(provider.name());
      for (var entry : entries) {
        if (!supportsText(entry, dashscope)) continue;
        var id = entry.path(dashscope ? "model" : "id").asText("").strip();
        if (id.isEmpty() || id.length() > 256 || id.chars().anyMatch(Character::isISOControl)) continue;
        var name = entry.path("name").asText("").strip();
        if (name.isEmpty() || name.length() > 200 || name.chars().anyMatch(Character::isISOControl))
          name = provider.model(id).map(ModelCatalog.Model::name).orElse(id);
        int maxOutput = dashscope ? entry.at("/model_info/max_output_tokens").asInt(0)
            : entry.path("max_output_tokens").asInt(0);
        models.putIfAbsent(id, new Model(id, name, maxOutput));
      }
      if (!dashscope) return List.copyOf(models.values());
      processed += entries.size();
      var total = output.path("total");
      if (!total.isIntegralNumber() || total.asLong() < 0 || output.path("page_no").asInt() != page)
        throw invalidResponse(provider.name());
      if (processed >= total.asLong()) return List.copyOf(models.values());
      if (entries.isEmpty()) throw invalidResponse(provider.name());
    }
    throw new IllegalStateException(provider.name() + "的模型目录超出查询上限，请联系运维核对供应商接口");
  }

  private JsonNode get(String provider, String url, String key, long deadline) {
    try {
      long remaining = deadline - System.nanoTime();
      if (remaining <= 0) throw new java.net.http.HttpTimeoutException("Model discovery");
      var request = HttpRequest.newBuilder(URI.create(url))
          .timeout(Duration.ofNanos(remaining))
          .header("Authorization", "Bearer " + key)
          .header("Accept", "application/json")
          .GET()
          .build();
      var response = http.send(request, HttpResponse.BodyHandlers.limiting(
          HttpResponse.BodyHandlers.ofByteArray(), MAX_BODY));
      return switch (response.statusCode()) {
        case 200 -> json.readTree(response.body());
        case 401 -> throw new IllegalArgumentException(provider + "未接受此 API 密钥，请核对密钥及所属地区");
        case 403 -> throw new IllegalArgumentException(provider + "拒绝查询模型，请核对该密钥的查询权限");
        case 404, 405, 501 -> throw new IllegalStateException(provider + "的模型查询接口不可用，请联系运维核对地址");
        case 429 -> throw new IllegalStateException(provider + "限制了查询频率，请稍后重试");
        default -> throw new IllegalStateException(provider + "模型查询失败（HTTP " + response.statusCode() + "），请稍后重试");
      };
    } catch (java.net.http.HttpTimeoutException failure) {
      throw new IllegalStateException(provider + "模型查询超时，请重试");
    } catch (InterruptedException failure) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(provider + "模型查询已中断，请重试");
    } catch (IOException failure) {
      throw new IllegalStateException(provider + "模型查询连接失败或响应过大，请重试");
    } catch (JacksonException failure) {
      throw invalidResponse(provider);
    }
  }

  private static IllegalStateException invalidResponse(String provider) {
    return new IllegalStateException(provider + "返回的模型目录格式异常，请联系运维核对接口");
  }

  private static boolean supportsText(JsonNode model, boolean dashscope) {
    String domain = model.path("domain").asText("");
    if (!domain.isEmpty() && !Set.of("LLM", "VLM").contains(domain)) return false;
    if (dashscope) {
      var modalities = model.path("inference_metadata");
      return acceptsText(modalities.path("request_modality")) && acceptsText(modalities.path("response_modality"));
    }
    var modalities = model.path("modalities");
    return acceptsText(model.path("input_modalities")) && acceptsText(model.path("output_modalities"))
        && acceptsText(modalities.path("input_modalities")) && acceptsText(modalities.path("output_modalities"));
  }

  private static boolean acceptsText(JsonNode modalities) {
    if (!modalities.isArray() || modalities.isEmpty()) return true;
    for (var item : modalities) if ("text".equalsIgnoreCase(item.asText())) return true;
    return false;
  }
}
