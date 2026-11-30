package mailuo.workbench.ai.modelgateway.api;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

public final class ModelAccounting {
  private ModelAccounting() {}
  // Funding comes from the reservation path, separately from the server-selected work type.
  public enum PersonalWork { GENERAL_CHAT, GENERAL_INTENT, CONTRACT, PROJECT_STAGE, SPEECH_PROOFREAD, ACTION_DRAFT, PENDING_INTERPRETATION }
  public static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
  public record Range(LocalDate from, LocalDate to) {
    public Range {
      if (to == null) to = LocalDate.now(ZONE);
      if (from == null) from = to.minusDays(29);
      if (from.isAfter(to) || to.toEpochDay() - from.toEpochDay() >= 366)
        throw new IllegalArgumentException("请选择 1 至 366 个自然日");
    }
  }
  public record Row(LocalDate day,String personId,String personName,String workType,String funding,String source,
      String currency,long calls,long inputTokens,long outputTokens,long actualTokens,long heldTokens,
      String configuredCost,long unpricedCalls,long unreportedCalls) {
    public Row named(String name) {
      return new Row(day,personId,name,workType,funding,source,currency,calls,inputTokens,outputTokens,actualTokens,
          heldTokens,configuredCost,unpricedCalls,unreportedCalls);
    }
  }
  public record Report(LocalDate from,LocalDate to,String timeZone,List<Row> rows) {}
  public record DirectRequest(UUID requestId,String routeId,Long routeVersion,Long inputBytes,Integer messageCount) {
    public DirectRequest {
      if (requestId == null || routeId == null || routeId.isBlank() || routeVersion == null || routeVersion < 1
          || inputBytes == null || inputBytes < 1 || inputBytes > Integer.MAX_VALUE || messageCount == null
          || messageCount < 1 || messageCount > inputBytes) throw new IllegalArgumentException("请核对桌面调用请求、路由版本与输入大小");
    }
    @com.fasterxml.jackson.annotation.JsonAnySetter
    public void unknown(String key,Object value) { throw new IllegalArgumentException("桌面预留含不支持的字段"); }
  }
  public record Reservation(UUID callId,String state,boolean replayed) {}
  public record Receipt(String state,Long inputTokens,Long outputTokens,String responseId) {
    public Receipt {
      if (!"SUCCEEDED".equals(state) && !"UNKNOWN".equals(state)
          || (inputTokens == null) != (outputTokens == null)
          || inputTokens != null && (inputTokens < 0 || outputTokens < 0 || inputTokens > Integer.MAX_VALUE || outputTokens > Integer.MAX_VALUE || !"SUCCEEDED".equals(state))
          || responseId != null && (responseId.length() > 256 || responseId.chars().anyMatch(Character::isISOControl)))
        throw new IllegalArgumentException("桌面回执中的状态、用量或供应商回执编号无效");
    }
    @com.fasterxml.jackson.annotation.JsonAnySetter
    public void unknown(String key,Object value) { throw new IllegalArgumentException("桌面回执含不支持的字段"); }
  }
}
