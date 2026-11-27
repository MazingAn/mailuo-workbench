package mailuo.workbench.platform.metrics.api;

import java.time.Instant;
import java.util.List;
import java.util.function.Consumer;

/** 业务提供方按时间和归属选取正式事实，再按稳定编号与版本读取一页原始业务证据。 */
public interface MonthlyMetricProvider {
  record Period(Instant startInclusive, Instant endExclusive, Instant asOf) {}

  record Reference(String sourceId, String organizationId, long version) {
    public Reference {
      if (sourceId == null || sourceId.isBlank() || organizationId == null || organizationId.isBlank() || version < 1)
        throw new IllegalStateException("指标引用缺少正式业务编号、归属部门或版本");
    }
  }

  String code();

  /** ownerId 为空表示企业范围，同一报告中每个 sourceId 仅可出现一次。 */
  void select(Period period, String ownerId, Consumer<Reference> selected);

  /** 按引用输入顺序返回；不能还原原版本时应抛错。 */
  List<? extends MonthlyMetrics.Evidence> evidence(List<Reference> references);
}
