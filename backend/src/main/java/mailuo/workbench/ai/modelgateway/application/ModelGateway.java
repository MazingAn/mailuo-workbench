package mailuo.workbench.ai.modelgateway.application;

import java.net.URI;

import java.nio.charset.StandardCharsets;
import java.util.*;
import mailuo.workbench.ai.modelgateway.api.MeetingInference;
import mailuo.workbench.ai.modelgateway.api.ModelAccounting;
import mailuo.workbench.ai.modelgateway.api.ModelAccounting.*;
import mailuo.workbench.ai.modelgateway.port.out.ModelProvider;
import mailuo.workbench.ai.modelgateway.domain.ModelCatalog;
import mailuo.workbench.ai.modelgateway.domain.ModelRoute;
import mailuo.workbench.ai.modelgateway.port.out.ModelStore;
import mailuo.workbench.platform.directory.api.DirectoryQuery;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.ResourceAccess;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 企业统一转发入口，管理供应商配置、授权、额度及调用记录；受控客户端按授权领取模型连接。 */
public final class ModelGateway implements mailuo.workbench.ai.modelgateway.api.ModelExecution, MeetingInference {
  private final ModelStore store;
  private final DirectoryQuery directory;
  private final ResourceAccess access;
  private final String initialDefault;
  private final ModelCatalog catalog;
  private final JsonMapper json = JsonMapper.builder().build();
  private final ModelProvider provider;

  public ModelGateway(ModelStore store, DirectoryQuery directory, ResourceAccess access, String initialDefault,
      ModelCatalog catalog, ModelProvider provider) {
    this.provider = Objects.requireNonNull(provider);
    this.store = store;
    this.directory = directory;
    this.access = access;
    this.initialDefault = initialDefault;
    this.catalog = catalog;
  }

  public List<ModelRoute> routes(Actor actor) {
    var allowed = store.allowances(actor.employeeId());
    return availableRoutes()
        .filter(
            r ->
                actor.superAdmin()
                    || (r.enabled()
                        && allowed.stream()
                            .anyMatch(a -> a.enabled() && a.routeId().equals(r.id()))))
        .map(ModelRoute::redacted)
        .toList();
  }

  public List<ModelRoute> configurations(Actor actor) {
    access.require(actor, "models.manage", null, null);
    return store.routes().stream().map(ModelRoute::redacted).toList();
  }

  public void save(Actor actor, ModelRoute route) {
    access.require(actor, "models.manage", null, null);
    if (ModelCatalog.manages(route.id()))
      throw new IllegalArgumentException("预置供应商请通过模型订阅设置修改");
    store.save(route);
  }

  public record Option(String id, String name) {}
  public record ProviderOption(String id, String name) {}
  public record DiscoveryRequest(String providerId, String apiKey) {
    @Override public String toString() { return "DiscoveryRequest[providerId=" + providerId + "]"; }
  }
  public record Subscription(String id, String name, String providerId, String modelId, String modelName,
                             boolean enabled, boolean available, boolean needsKey, long version) {}
  public record Settings(List<ProviderOption> providers, List<Subscription> routes, String defaultRouteId) {}
  public record Selection(String providerId, String modelId, String apiKey, Boolean enabled, Long version) {
    @com.fasterxml.jackson.annotation.JsonAnySetter
    public void unknown(String name, Object ignored) {
      throw new IllegalArgumentException("模型订阅只接受供应商、模型、密钥和启停状态");
    }

    @Override public String toString() { return "Selection[providerId=" + providerId + ", modelId=" + modelId + "]"; }
  }

  public Settings settings(Actor actor) {
    access.require(actor, "models.manage", null, null);
    var providers = catalog.providers().stream()
        .map(provider -> new ProviderOption(provider.id(), provider.name())).toList();
    var saved = store.routes();
    var views = saved.stream().map(route -> {
      var provider = catalog.providerForRoute(route.id()).orElse(null);
      boolean needsKey = provider != null && !canReuseKey(route, provider);
      return new Subscription(route.id(), provider == null ? route.name() : provider.name(),
          provider == null ? null : provider.id(), route.model(), provider == null ? route.model() : provider.modelName(route),
          route.enabled(), effectiveRoute(route).isPresent(), needsKey, route.version());
    }).toList();
    var available = saved.stream().flatMap(route -> effectiveRoute(route).stream()).filter(ModelRoute::enabled).toList();
    return new Settings(providers, views, findDefault(available).map(ModelRoute::id).orElse(null));
  }

  public List<Option> discoverModels(Actor actor, DiscoveryRequest request) {
    access.require(actor, "models.manage", null, null);
    var provider = requireProvider(request.providerId());
    String key = normalizeKey(request.apiKey());
    if (key == null) key = savedKey(savedSubscription(provider), provider);
    return this.provider.list(provider, key).stream().map(model -> new Option(model.id(), model.name())).toList();
  }

  public void saveSubscription(Actor actor, Selection selection) {
    access.require(actor, "models.manage", null, null);
    if (selection == null || selection.version() == null || selection.version() < 0 || selection.enabled() == null)
      throw new IllegalArgumentException("请核对模型订阅版本和状态");
    var provider = requireProvider(selection.providerId());
    if (selection.modelId() == null || selection.modelId().isBlank())
      throw new IllegalArgumentException("请从供应商返回的列表中选择模型");
    var previous = savedSubscription(provider);
    long version = previous == null ? 0 : previous.version();
    if (selection.version() != version) throw new IllegalStateException("模型设置已变更，请刷新后重试");
    String key = normalizeKey(selection.apiKey());
    String lookupKey = key == null ? savedKey(previous, provider) : key;
    if (key == null && previous.model().equals(selection.modelId())) {
      store.save(provider.route(previous.model(), provider.modelName(previous), previous.maxOutput(),
          null, selection.enabled(), version));
      return;
    }
    var model = this.provider.list(provider, lookupKey).stream()
        .filter(option -> option.id().equals(selection.modelId())).findFirst()
        .orElseThrow(() -> new IllegalArgumentException("供应商模型列表未返回该模型，请重新查询后选择"));
    store.save(provider.route(model.id(), model.name(), model.maxOutput(), key, selection.enabled(), version));
  }

  private ModelCatalog.Provider requireProvider(String id) {
    return catalog.provider(id).orElseThrow(() -> new IllegalArgumentException("请选择供应商"));
  }

  private ModelRoute savedSubscription(ModelCatalog.Provider provider) {
    return store.routes().stream().filter(route -> route.id().equals(provider.routeId())).findFirst().orElse(null);
  }

  private static String normalizeKey(String value) {
    if (value == null || value.isBlank()) return null;
    String key = value.strip();
    if (key.length() > 2048 || key.chars().anyMatch(ch -> ch < 33 || ch > 126))
      throw new IllegalArgumentException("请核对供应商 API 密钥");
    return key;
  }

  private static String savedKey(ModelRoute previous, ModelCatalog.Provider provider) {
    if (!canReuseKey(previous, provider))
      throw new IllegalArgumentException("请填写该供应商的 API 密钥");
    return previous.apiKey();
  }

  private static boolean canReuseKey(ModelRoute saved, ModelCatalog.Provider provider) {
    return saved != null && saved.apiKey() != null && !saved.apiKey().isBlank()
        && saved.baseUrl().equals(provider.baseUrl());
  }

  private Optional<ModelRoute> effectiveRoute(ModelRoute route) {
    if (ModelCatalog.manages(route.id()) && (route.apiKey() == null || route.apiKey().isBlank())) return Optional.empty();
    return catalog.effectiveRoute(route);
  }

  private java.util.stream.Stream<ModelRoute> availableRoutes() {
    return store.routes().stream().flatMap(route -> effectiveRoute(route).stream());
  }

  public List<ModelStore.Allowance> allowances(Actor actor, String person) {
    access.require(actor, "models.manage", null, null);
    return store.allowances(person);
  }

  public void allow(Actor actor, ModelStore.Allowance allowance) {
    access.require(actor, "models.manage", null, null);
    if (directory.findPerson(allowance.personId()).isEmpty())
      throw new IllegalArgumentException("员工不存在");
    if (store.routes().stream().noneMatch(r -> r.id().equals(allowance.routeId())))
      throw new IllegalArgumentException("模型不存在");
    store.allow(allowance);
  }

  public List<Map<String, Object>> usage(Actor actor, String person, int days) {
    if (!actor.employeeId().equals(person)) access.require(actor, "models.manage", null, null);
    return store.usage(person, days);
  }

  public List<ModelStore.DailyQuota> personalQuotas(Actor actor) {
    return store.personalQuotas(actor.employeeId());
  }

  public Report companyUsage(Actor actor, java.time.LocalDate from, java.time.LocalDate to) {
    access.require(actor,"models.manage",null,null);
    var range = new Range(from,to);
    var rows = store.companyUsage(range);
    var names = directory.personNames(rows.stream().map(Row::personId).distinct().toList());
    return new Report(range.from(),range.to(),ModelAccounting.ZONE.getId(),
        rows.stream().map(row -> row.named(names.getOrDefault(row.personId(),row.personId()))).toList());
  }

  public Reservation reserveDesktopContract(Actor actor,String scope,boolean extraction,DirectRequest request) {
    var previous = store.priorDirect(actor.employeeId(),scope,request);
    if (previous.isPresent()) return previous.get();
    var route = authorizedDefault(actor);
    if (!route.id().equals(request.routeId()) || request.routeVersion() != route.version())
      throw new IllegalStateException("模型路由已变化，请重新领取连接");
    int output = outputLimit(route,catalog.thinking(route),extraction);
    return store.reserveDirect(actor.employeeId(),scope,request,route,
        request.inputBytes() + request.messageCount() * 16L + output,actor.superAdmin(),catalog.hasConfiguredPrice(route));
  }
  public void acceptDesktopReceipt(Actor actor,String scope,UUID call,Receipt receipt) {
    store.receipt(actor.employeeId(),scope,call,receipt);
  }

  public String selectedDefault(Actor actor) {
    access.require(actor, "models.manage", null, null);
    return store.defaultRoute().orElse(null);
  }

  public void selectDefault(Actor actor, String id) {
    access.require(actor, "models.manage", null, null);
    if (availableRoutes().noneMatch(route -> route.enabled() && route.id().equals(id)))
      throw new IllegalArgumentException("请选择已启用的模型");
    store.selectDefault(id);
  }

  public DefaultModel defaultModel(Actor actor) {
    var route = authorizedDefault(actor);
    return new DefaultModel(route.id(), route.name());
  }

  private ModelRoute companyDefault() {
    return findDefault(availableRoutes().filter(ModelRoute::enabled).toList())
        .orElseThrow(() -> new Blocked(Block.NO_DEFAULT,"请在公司工作站启用全局模型，并在有多个模型时指定默认路由"));
  }

  private ModelRoute authorizedDefault(Actor actor) {
    var route = companyDefault();
    if (!actor.superAdmin() && store.allowances(actor.employeeId()).stream()
        .noneMatch(allowance -> allowance.enabled() && allowance.routeId().equals(route.id())))
      throw new Blocked(Block.NOT_AUTHORIZED,"当前员工未获授权使用公司的默认模型");
    return route;
  }

  public DesktopModel desktopModel(Actor actor, boolean extraction) {
    var route = authorizedDefault(actor);
    var endpoint = URI.create(route.baseUrl() + "/chat/completions");
    if (!"https".equals(endpoint.getScheme()) && !Set.of("localhost", "127.0.0.1", "[::1]").contains(endpoint.getHost()))
      throw new IllegalStateException("客户端直连的模型地址需要使用 HTTPS");
    var options = json.createObjectNode();
    var thinking = catalog.thinking(route);
    int output = outputLimit(route,thinking,extraction);
    responseOptions(options, route, thinking, output);
    return new DesktopModel(route.id(), route.version(), route.model(), endpoint.toString(), route.apiKey(), options);
  }

  private static int outputLimit(ModelRoute route,ModelCatalog.Thinking thinking,boolean extraction) {
    return extraction && thinking != ModelCatalog.Thinking.LOW && thinking != ModelCatalog.Thinking.LOW_EFFORT_ONLY
        ? Math.min(5000,route.maxOutput()) : route.maxOutput();
  }

  private void responseOptions(tools.jackson.databind.node.ObjectNode payload, ModelRoute route,
      ModelCatalog.Thinking thinking, int output) {
    payload.put(catalog.usesCompletionTokenLimit(route) ? "max_completion_tokens" : "max_tokens", output);
    switch (thinking) {
      case DISABLED -> payload.putObject("thinking").put("type", "disabled");
      case ENABLE_THINKING_FALSE -> payload.put("enable_thinking", false);
      case LOW -> {
        payload.putObject("thinking").put("type", "enabled");
        payload.put("reasoning_effort", "low");
      }
      case LOW_EFFORT_ONLY -> payload.put("reasoning_effort", "low");
      case PROVIDER_DEFAULT -> { }
    }
  }

  public Optional<DefaultModel> documentVisionModel(Actor actor) {
    var enabled = availableRoutes().filter(ModelRoute::enabled).toList();
    var allowed = actor.superAdmin() ? Set.<String>of() : store.allowances(actor.employeeId()).stream()
        .filter(ModelStore.Allowance::enabled).map(ModelStore.Allowance::routeId).collect(java.util.stream.Collectors.toSet());
    var vision = enabled.stream().filter(catalog::supportsImageInput)
        .filter(route -> actor.superAdmin() || allowed.contains(route.id())).toList();
    return findDefault(enabled).filter(vision::contains).or(() -> vision.size() == 1
        ? Optional.of(vision.getFirst()) : Optional.empty()).map(route -> new DefaultModel(route.id(), route.name()));
  }

  private Optional<ModelRoute> findDefault(List<ModelRoute> enabled) {
    String id = store.defaultRoute().orElse(initialDefault);
    if (id == null || id.isBlank()) return enabled.size() == 1 ? Optional.of(enabled.getFirst()) : Optional.empty();
    return enabled.stream().filter(item -> item.id().equals(id.strip())).findFirst();
  }

  public String extract(Actor actor, DefaultModel model, String system, String input) {
    return extract(actor,model,system,input,PersonalWork.GENERAL_CHAT);
  }
  @Override public String extract(Actor actor, DefaultModel model, String system, String input, PersonalWork work) {
    return extract(actor, model.id(), system, input, null, null, Objects.requireNonNull(work));
  }

  @Override public String extractMeeting(Actor actor, Operation operation, String system, String input) {
    return extract(actor, companyDefault().id(), system, input, null, Objects.requireNonNull(operation), null);
  }

  public String transcribeDocumentPage(Actor actor, DefaultModel model, String system, String input, byte[] jpeg) {
    if (jpeg == null || jpeg.length == 0 || jpeg.length > 4_000_000)
      throw new IllegalArgumentException("合同单页图像无法用于视觉复核");
    return extract(actor, model.id(), system, input, jpeg, null, PersonalWork.CONTRACT);
  }

  private String extract(Actor actor, String routeId, String system, String input, byte[] jpeg, Operation operation, PersonalWork work) {
    var request = json.createObjectNode();
    request.put("model", routeId);
    var messages = request.putArray("messages");
    messages.addObject().put("role", "system").put("content", system);
    messages.addObject().put("role", "user").put("content", input);
    var choice = complete(actor, request, true, jpeg, null, false, operation,work).path("choices").path(0);
    var text = choice.path("message").path("content").asText("");
    if (text.isBlank() || "length".equals(choice.path("finish_reason").asText()))
      throw new IllegalStateException("全局模型未返回完整的提取结果");
    return text;
  }

  public JsonNode complete(Actor actor, JsonNode request) {
    return complete(actor,request,PersonalWork.GENERAL_CHAT);
  }
  public JsonNode complete(Actor actor, JsonNode request, PersonalWork work) {
    return complete(actor,request,false,null,null,false,null,Objects.requireNonNull(work));
  }

  public JsonNode completeIntent(Actor actor, JsonNode request) {
    return completeIntent(actor,request,PersonalWork.GENERAL_INTENT);
  }
  public JsonNode completeIntent(Actor actor, JsonNode request, PersonalWork work) {
    try {
      return complete(actor,request,false,null,null,true,null,Objects.requireNonNull(work));
    } catch (mailuo.workbench.platform.identity.api.AccessDenied revoked) {
      // The allowance can be revoked between default-model selection and reservation.
      throw new Blocked(Block.NOT_AUTHORIZED, "当前员工未获授权使用公司的默认模型");
    }
  }

  public JsonNode stream(Actor actor,JsonNode request,java.util.function.Consumer<JsonNode> frames){
    return complete(actor,request,false,null,java.util.Objects.requireNonNull(frames),false,null,PersonalWork.GENERAL_CHAT);
  }
  private JsonNode complete(Actor actor,JsonNode request,boolean extracting,byte[] pageImage,
      java.util.function.Consumer<JsonNode> frames,boolean intent,Operation operation,PersonalWork work){
    if ((request.hasNonNull("tools") && !request.path("tools").isEmpty())
        || (request.hasNonNull("functions") && !request.path("functions").isEmpty()))
      throw new IllegalArgumentException("基础模型入口仅接收文字，不开放工具调用");
    var route =
        availableRoutes()
            .filter(r -> r.id().equals(request.path("model").asText()) && r.enabled())
            .findFirst()
            .orElseThrow(() -> new IllegalArgumentException("未找到可用模型"));
    if (pageImage != null && !catalog.supportsImageInput(route))
      throw new IllegalStateException("当前模型未配置视觉输入");
    var thinking = catalog.thinking(route);
    boolean lowEffortOnly = thinking == ModelCatalog.Thinking.LOW_EFFORT_ONLY;
    var messages = new ArrayList<Map<String, Object>>();
    var input = request.path("messages");
    if (!input.isArray() || input.isEmpty() || input.size() > 100)
      throw new IllegalArgumentException("请提供有效对话");
    int bytes = 0;
    for (var item : input) {
      String role = item.path("role").asText();
      if (!Set.of("user", "assistant", "system", "developer").contains(role))
        throw new IllegalArgumentException("对话角色不受支持");
      var content = item.path("content");
      String text;
      if (content.isTextual()) text = content.asText();
      else if (content.isArray()) {
        var builder = new StringBuilder();
        for (var block : content) {
          if (!block.path("type").asText().equals("text"))
            throw new IllegalArgumentException("当前入口仅接收文字");
          builder.append(block.path("text").asText());
        }
        text = builder.toString();
      } else throw new IllegalArgumentException("对话内容须为文字");
      bytes += text.getBytes(StandardCharsets.UTF_8).length;
      var message = new HashMap<String, Object>(Map.of("role", role.equals("developer") ? "system" : role, "content", text));
      if (pageImage != null && role.equals("user")) {
        String data = "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(pageImage);
        message.put("content", List.of(Map.of("type", "text", "text", text),
            Map.of("type", "image_url", "image_url", Map.of("url", data))));
      }
      if (lowEffortOnly && role.equals("assistant") && item.path("reasoning_content").isTextual()) {
        var reasoning = item.path("reasoning_content").asText();
        bytes += reasoning.getBytes(StandardCharsets.UTF_8).length;
        message.put("reasoning_content", reasoning);
      }
      messages.add(message);
    }
    if (bytes > 131072) throw new IllegalArgumentException("本次文字超过 128KB，请分段处理");
    int defaultOutput = outputLimit(route,thinking,extracting);
    int output = Math.min(request.path("max_tokens").asInt(defaultOutput), route.maxOutput());
    if (output < 1) throw new IllegalArgumentException("输出上限无效");
    long reserveTokens = (long) bytes + messages.size() * 16L + output + (pageImage == null ? 0 : 8192);
    var call = operation == null
        ? store.reserve(actor.employeeId(), route, reserveTokens, actor.superAdmin(),work)
        : store.reserveMeeting(actor.employeeId(), route, reserveTokens, operation);
    try {
      var payload = json.createObjectNode().put("model", route.model()).put("stream", frames!=null);
      payload.set("messages", json.valueToTree(messages));
      responseOptions(payload, route, thinking, output);
      if (intent && "catalog-glm".equals(route.id()) && "glm-5.3-flash".equals(route.model())) payload.put("temperature",0);
      if(frames!=null)payload.putObject("stream_options").put("include_usage",true);
      var result = frames==null?provider.complete(route,payload):provider.stream(route,payload,frame->{
        var safe=json.createObjectNode().put("id",call.toString()).put("model",route.id()).put("object","chat.completion.chunk");
        var delta=frame.path("choices").path(0).path("delta");
        if(delta.hasNonNull("tool_calls")||delta.hasNonNull("function_call"))throw new IllegalStateException("基础入口未开放工具");
        var choice=safe.putArray("choices").addObject().put("index",0);var clean=choice.putObject("delta");
        if(delta.path("content").isTextual())clean.put("content",delta.path("content").asText());
        // 思考阶段只发状态；正文和语音不混入供应商内部推理内容。
        if(delta.path("reasoning_content").isTextual()&&!delta.path("reasoning_content").asText().isEmpty())clean.put("reasoning",true);
        if(frame.path("choices").path(0).hasNonNull("finish_reason"))choice.set("finish_reason",frame.path("choices").path(0).get("finish_reason"));
        if(frame.hasNonNull("usage"))safe.set("usage",frame.get("usage"));frames.accept(safe);
      });
      if (!result.path("choices").isArray() || result.path("choices").isEmpty())
        throw new IllegalStateException("模型响应缺少正文");
      if (result.path("choices").get(0).path("message").hasNonNull("tool_calls"))
        throw new IllegalStateException("模型请求了未开放工具");
      var usage = result.path("usage");
      boolean reported =
          usage.path("prompt_tokens").canConvertToLong()
              && usage.path("completion_tokens").canConvertToLong();
      long prompt = reported ? usage.path("prompt_tokens").asLong() : 0;
      long completion = reported ? usage.path("completion_tokens").asLong() : 0;
      if (prompt < 0 || completion < 0) throw new IllegalStateException("模型返回无效计量");
      store.finish(call, prompt, completion, reported, "SUCCEEDED", null, route, catalog.hasConfiguredPrice(route));
      var safe = json.createObjectNode();
      safe.put("id", call.toString());
      safe.put("object", "chat.completion");
      safe.put("model", route.id());
      safe.set("choices", result.get("choices"));
      if (reported) safe.set("usage", usage);
      return safe;
    } catch (InterruptedException failure) {
      Thread.currentThread().interrupt();
      store.finish(call, 0, 0, false, "UNKNOWN", "INTERRUPTED", route);
      throw new IllegalStateException("模型调用被中断，结果及额度待核实", failure);
    } catch (Exception failure) {
      store.finish(call, 0, 0, false, "UNKNOWN", "UPSTREAM_ERROR", route);
      throw new IllegalStateException("模型调用未完成，已保留调用记录及待核实额度", failure);
    }
  }

  public String sse(JsonNode result) {
    var first = result.path("choices").get(0);
    var chunk = json.createObjectNode();
    chunk.put("id", result.path("id").asText());
    chunk.put("object", "chat.completion.chunk");
    chunk.put("model", result.path("model").asText());
    var choice = json.createObjectNode();
    choice.put("index", 0);
    choice.set("delta", first.path("message"));
    choice.put("finish_reason", "stop");
    chunk.putArray("choices").add(choice);
    if (result.has("usage")) chunk.set("usage", result.get("usage"));
    return "data: " + json.writeValueAsString(chunk) + "\n\ndata: [DONE]\n\n";
  }
}
