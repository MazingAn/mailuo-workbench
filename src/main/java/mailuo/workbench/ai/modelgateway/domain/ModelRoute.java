package mailuo.workbench.ai.modelgateway.domain;

import java.math.BigDecimal;
import java.net.URI;

public record ModelRoute(
    String id,
    String name,
    String baseUrl,
    String model,
    String apiKey,
    boolean enabled,
    long version,
    BigDecimal inputPrice,
    BigDecimal outputPrice,
    String currency,
    int maxOutput) {
  public ModelRoute {
    if (id == null
        || !id.matches("[a-zA-Z0-9_-]{1,128}")
        || name == null
        || name.isBlank()
        || name.length() > 200
        || model == null
        || model.isBlank()
        || model.length() > 256
        || version < 0
        || maxOutput < 1
        || maxOutput > 32768
        || inputPrice == null
        || outputPrice == null
        || inputPrice.signum() < 0
        || outputPrice.signum() < 0
        || currency == null
        || !currency.matches("[A-Z]{3,12}")) throw new IllegalArgumentException("请核对模型参数和价格");
    var uri = URI.create(baseUrl);
    String host = uri.getHost();
    boolean local = localAddress(host);
    if (host == null
        || uri.getUserInfo() != null
        || uri.getQuery() != null
        || uri.getFragment() != null
        || (!"https".equals(uri.getScheme()) && !("http".equals(uri.getScheme()) && local)))
      throw new IllegalArgumentException("模型地址请使用 HTTPS 或受信局域网 HTTP，不包含凭据或查询参数");
    baseUrl = baseUrl.replaceAll("/+$", "");
    var ceiling = new BigDecimal("999999999999.999999");
    if (inputPrice.compareTo(ceiling) > 0
        || outputPrice.compareTo(ceiling) > 0
        || inputPrice.stripTrailingZeros().scale() > 6
        || outputPrice.stripTrailingZeros().scale() > 6)
      throw new IllegalArgumentException("价格最多保留六位小数且不超过关系库数值范围");
  }

  private static boolean localAddress(String host) {
    if (host == null) return false;
    if (java.util.Set.of("localhost", "127.0.0.1", "::1", "[::1]").contains(host)) return true;
    if (!host.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}")) return false;
    int[] octets = java.util.Arrays.stream(host.split("\\.")).mapToInt(Integer::parseInt).toArray();
    if (java.util.Arrays.stream(octets).anyMatch(o -> o > 255)) return false;
    return octets[0] == 10
        || (octets[0] == 192 && octets[1] == 168)
        || (octets[0] == 172 && octets[1] >= 16 && octets[1] <= 31);
  }

  @Override
  public String toString() {
    return "ModelRoute[id=" + id + ", model=" + model + "]";
  }

  public ModelRoute redacted() {
    return new ModelRoute(
        id,
        name,
        baseUrl,
        model,
        "",
        enabled,
        version,
        inputPrice,
        outputPrice,
        currency,
        maxOutput);
  }
}
