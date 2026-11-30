package mailuo.workbench.business.meetings.domain;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import mailuo.workbench.business.meetings.api.MeetingFile.Material;

public final class MeetingChecks {
  private MeetingChecks() {}
  public static String text(String value, String field, int max) {
    if (value == null || value.isBlank() || value.strip().length() > max)
      throw new IllegalArgumentException(field + "为空或超出长度限制");
    return value.strip();
  }
  public static <T> List<T> list(List<T> value, String field, int max) {
    if (value == null || value.size() > max || value.stream().anyMatch(java.util.Objects::isNull))
      throw new IllegalArgumentException(field + "格式或数量无效");
    return List.copyOf(value);
  }
  public static List<String> lines(List<String> value, String label, int maxItems, int maxLength) {
    return list(value, label, maxItems).stream().map(v -> text(v, label, maxLength)).toList();
  }
  public static List<Material> materials(List<Material> items) {
    return list(items == null ? List.of() : items, "会议资料", 30).stream().map(m -> {
      var url = text(m.url(), "资料链接", 2048);
      var uri = URI.create(url);
      if (uri.getHost() == null || uri.getUserInfo() != null || !("https".equalsIgnoreCase(uri.getScheme())
          || "http".equalsIgnoreCase(uri.getScheme()))) throw new IllegalArgumentException("资料需要有效的 HTTP 或 HTTPS 链接");
      return new Material(text(m.title(), "资料标题", 200), url);
    }).toList();
  }
  public static Duration window(Instant from, Instant to, Duration max) {
    if (from == null || to == null || !to.isAfter(from) || Duration.between(from, to).compareTo(max) > 0)
      throw new IllegalArgumentException("时间段无效或跨度过长");
    return Duration.between(from, to);
  }
}
