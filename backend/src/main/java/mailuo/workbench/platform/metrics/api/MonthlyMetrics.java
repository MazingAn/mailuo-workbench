package mailuo.workbench.platform.metrics.api;

import java.time.Instant;
import java.time.YearMonth;
import java.util.List;

/** 报告读者和范围由调用方根据本次认证确定。 */
public interface MonthlyMetrics {
  enum Scope { COMPANY, SELF }

  record Department(String organizationId, String organizationName, long count) {}

  record Summary(String reportId, String metric, String month, String zoneId, Instant asOf,
                 Scope scope, long total, List<Department> departments) {}

  /** 证据的业务字段由提供该指标的模块定义。 */
  interface Evidence {}

  record EvidencePage(List<? extends Evidence> items, String nextCursor) {}

  final class Missing extends RuntimeException {
    public Missing() { super("指标或查询结果不存在，或当前主体无权读取"); }
  }

  Summary query(String metric, YearMonth month, String actorId, Scope scope);

  EvidencePage evidence(String metric, String reportId, String organizationId, String cursor,
                        int limit, String actorId, Scope scope);
}
