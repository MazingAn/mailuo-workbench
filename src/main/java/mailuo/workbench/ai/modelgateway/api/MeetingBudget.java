package mailuo.workbench.ai.modelgateway.api;

import java.time.LocalDate;
import java.util.Map;
import mailuo.workbench.ai.modelgateway.api.MeetingInference.Operation;

public final class MeetingBudget {
  private MeetingBudget() {}
  public record Settings(Long dailyLimit, Integer warningPercent, Long version) {
    public Settings {
      if (dailyLimit == null || dailyLimit < 0 || dailyLimit > 1_000_000_000L)
        throw new IllegalArgumentException("会议每日额度须为 0 至 10 亿 Token");
      if (warningPercent == null || warningPercent < 1 || warningPercent > 99)
        throw new IllegalArgumentException("请设置 1 至 99 的会议额度预警百分比");
      if (version == null || version < 1) throw new IllegalArgumentException("缺少有效的预算版本");
    }
  }
  public record Totals(long calls, long inputTokens, long outputTokens, long heldTokens) {}
  public record Snapshot(LocalDate day, long dailyLimit, int warningPercent, long version,
      long inputTokens, long outputTokens, long heldTokens, long remainingTokens, long calls,
      long pendingCalls, long localAsrChunks, long localAsrAudioMs, String status,
      boolean canManage, Map<Operation,Totals> byOperation) {}
}
