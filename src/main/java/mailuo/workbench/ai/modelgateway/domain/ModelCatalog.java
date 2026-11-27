package mailuo.workbench.ai.modelgateway.domain;

import java.math.BigDecimal;
import java.net.URI;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;

/** Operator-managed endpoints and model-specific runtime settings. Contains no credentials. */
public record ModelCatalog(List<Provider> providers) {
  private static final String ROUTE_PREFIX = "catalog-";

  public ModelCatalog {
    providers = List.copyOf(providers);
    var ids = new HashSet<String>();
    for (var provider : providers) {
      if (!ids.add(provider.id())) throw new IllegalArgumentException("模型目录的供应商编号重复");
    }
  }

  public enum Thinking {
    PROVIDER_DEFAULT, DISABLED, ENABLE_THINKING_FALSE, LOW, LOW_EFFORT_ONLY
  }

  public enum DiscoveryFormat { OPENAI, DASHSCOPE }

  public record Model(String id, String name, BigDecimal inputPrice, BigDecimal outputPrice,
                      int maxOutput, Thinking thinking, Boolean maxCompletionTokens, Boolean imageInput) {
    public Model(String id, String name, BigDecimal inputPrice, BigDecimal outputPrice, int maxOutput,
                 Thinking thinking, Boolean maxCompletionTokens) {
      this(id, name, inputPrice, outputPrice, maxOutput, thinking, maxCompletionTokens, null);
    }
    public Model {
      if (thinking == null) thinking = Thinking.PROVIDER_DEFAULT;
    }
  }

  public record Provider(String id, String name, String baseUrl, String currency,
                         @com.fasterxml.jackson.annotation.JsonAlias("models") List<Model> overrides,
                         String modelsUrl, DiscoveryFormat discoveryFormat) {
    private static final int DEFAULT_MAX_OUTPUT = 8192;

    public Provider {
      if (id == null || !id.matches("[a-z0-9-]{1,60}") || name == null || name.isBlank() || baseUrl == null)
        throw new IllegalArgumentException("请核对模型目录的供应商配置");
      baseUrl = baseUrl.strip().replaceAll("/+$", "");
      overrides = overrides == null ? List.of() : List.copyOf(overrides);
      if (discoveryFormat == null) discoveryFormat = DiscoveryFormat.OPENAI;
      if (modelsUrl == null) {
        if (discoveryFormat == DiscoveryFormat.DASHSCOPE)
          throw new IllegalArgumentException("百炼模型目录请配置查询地址");
        modelsUrl = baseUrl + "/models";
      }
      new ModelRoute(ROUTE_PREFIX + id, name, baseUrl, "example", null, false,
          0, BigDecimal.ZERO, BigDecimal.ZERO, currency, DEFAULT_MAX_OUTPUT);
      var base = URI.create(baseUrl);
      var discovery = URI.create(modelsUrl);
      if (!base.getScheme().equals(discovery.getScheme()) || !base.getHost().equalsIgnoreCase(discovery.getHost())
          || base.getPort() != discovery.getPort() || discovery.getUserInfo() != null
          || discovery.getQuery() != null || discovery.getFragment() != null)
        throw new IllegalArgumentException("模型查询地址必须与调用地址同源，且不包含凭据或查询参数");
      var ids = new HashSet<String>();
      for (var model : overrides) {
        if (model.name() == null || model.name().isBlank() || !ids.add(model.id()))
          throw new IllegalArgumentException("请核对供应商的模型名称或重复编号");
        // Use the same validation as saved routes for endpoints, prices, and output limits.
        new ModelRoute(ROUTE_PREFIX + id, name + " · " + model.name(), baseUrl, model.id(), null, false,
            0, model.inputPrice(), model.outputPrice(), currency, model.maxOutput());
      }
    }

    public String routeId() { return ROUTE_PREFIX + id; }

    public Optional<Model> model(String modelId) {
      return overrides.stream().filter(candidate -> candidate.id().equals(modelId)).findFirst();
    }

    public ModelRoute route(String modelId, String displayName, int upstreamMaxOutput,
                            String apiKey, boolean enabled, long version) {
      var override = model(modelId).orElse(null);
      int limit = override == null ? DEFAULT_MAX_OUTPUT : override.maxOutput();
      if (upstreamMaxOutput > 0) limit = Math.min(limit, upstreamMaxOutput);
      String label = displayName.isBlank() ? modelId : displayName;
      String routeName = name + " · " + label;
      return new ModelRoute(routeId(), routeName.substring(0, Math.min(200, routeName.length())),
          baseUrl, modelId, apiKey, enabled, version,
          override == null ? BigDecimal.ZERO : override.inputPrice(),
          override == null ? BigDecimal.ZERO : override.outputPrice(), currency, limit);
    }

    public String modelName(ModelRoute route) {
      String prefix = name + " · ";
      return route.name().startsWith(prefix) ? route.name().substring(prefix.length()) : route.model();
    }
  }

  public Optional<Provider> provider(String id) {
    return providers.stream().filter(provider -> provider.id().equals(id)).findFirst();
  }

  public static boolean manages(String routeId) { return routeId != null && routeId.startsWith(ROUTE_PREFIX); }

  public Optional<Provider> providerForRoute(String routeId) {
    return manages(routeId) ? provider(routeId.substring(ROUTE_PREFIX.length())) : Optional.empty();
  }

  public Optional<ModelRoute> effectiveRoute(ModelRoute saved) {
    if (!manages(saved.id())) return Optional.of(saved);
    return providerForRoute(saved.id()).filter(provider -> provider.baseUrl().equals(saved.baseUrl()))
        .map(provider -> provider.route(saved.model(), provider.modelName(saved), saved.maxOutput(),
            saved.apiKey(), saved.enabled(), saved.version()));
  }

  public Thinking thinking(ModelRoute route) {
    return variant(route).map(Model::thinking).orElse(Thinking.PROVIDER_DEFAULT);
  }

  public boolean usesCompletionTokenLimit(ModelRoute route) {
    return variant(route).map(model -> Boolean.TRUE.equals(model.maxCompletionTokens())).orElse(false);
  }

  public boolean hasConfiguredPrice(ModelRoute route) {
    return !manages(route.id()) || variant(route).isPresent();
  }

  public boolean supportsImageInput(ModelRoute route) {
    return variant(route).map(model -> Boolean.TRUE.equals(model.imageInput())).orElse(false);
  }

  private Optional<Model> variant(ModelRoute route) {
    return providerForRoute(route.id()).flatMap(provider -> provider.model(route.model()));
  }
}
