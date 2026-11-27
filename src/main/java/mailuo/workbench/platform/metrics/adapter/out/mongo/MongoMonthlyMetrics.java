package mailuo.workbench.platform.metrics.adapter.out.mongo;

import static com.mongodb.client.model.Aggregates.group;
import static com.mongodb.client.model.Aggregates.match;
import static com.mongodb.client.model.Filters.*;
import static com.mongodb.client.model.Indexes.ascending;
import static com.mongodb.client.model.Projections.include;

import com.mongodb.ReadPreference;
import com.mongodb.WriteConcern;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Accumulators;
import com.mongodb.client.model.IndexOptions;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;
import mailuo.workbench.platform.directory.api.DirectoryQuery.Organization;
import mailuo.workbench.platform.directory.api.DirectoryRoster;
import mailuo.workbench.platform.metrics.api.MonthlyMetricProvider;
import mailuo.workbench.platform.metrics.api.MonthlyMetricProvider.Period;
import mailuo.workbench.platform.metrics.api.MonthlyMetricProvider.Reference;
import mailuo.workbench.platform.metrics.api.MonthlyMetrics;
import org.bson.Document;
import org.bson.types.ObjectId;

public final class MongoMonthlyMetrics implements MonthlyMetrics {
  private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
  private static final Duration LIFETIME = Duration.ofDays(1);
  private static final int BATCH = 512;

  private final MongoCollection<Document> reports;
  private final MongoCollection<Document> members;
  private final Map<String, MonthlyMetricProvider> providers;
  private final DirectoryRoster directory;
  private final Clock clock;

  public MongoMonthlyMetrics(MongoDatabase database, List<MonthlyMetricProvider> providers,
                            DirectoryRoster directory, Clock clock) {
    var db = database.withReadPreference(ReadPreference.primary()).withWriteConcern(WriteConcern.MAJORITY);
    this.reports = db.getCollection("metric_reports");
    this.members = db.getCollection("metric_report_members");
    this.providers = providers.stream().collect(Collectors.toUnmodifiableMap(MonthlyMetricProvider::code, Function.identity()));
    this.directory = directory;
    this.clock = clock;
  }

  public void initializeIndexes() {
    var ttl = new IndexOptions().expireAfter(0L, TimeUnit.SECONDS);
    reports.createIndex(ascending("expiresAt"), ttl);
    members.createIndex(ascending("expiresAt"), ttl);
    members.createIndex(ascending("reportId", "sourceId"), new IndexOptions().unique(true));
    members.createIndex(ascending("reportId", "organizationId", "sourceId"));
  }

  @Override
  public Summary query(String metric, YearMonth month, String actorId, Scope scope) {
    var provider = provider(metric);
    requireReader(actorId, scope);
    var asOf = Instant.ofEpochMilli(clock.millis());
    if (month == null) month = YearMonth.from(asOf.atZone(ZONE));
    if (month.getYear() < 1 || month.getYear() > 9999) throw new IllegalArgumentException("报告年份无效");
    var period = new Period(month.atDay(1).atStartOfDay(ZONE).toInstant(),
        month.plusMonths(1).atDay(1).atStartOfDay(ZONE).toInstant(), asOf);
    var reportId = UUID.randomUUID().toString();
    var expiresAt = Date.from(asOf.plus(LIFETIME));
    try {
      var writer = new MemberWriter(reportId, expiresAt);
      provider.select(period, scope == Scope.SELF ? actorId : null, writer);
      writer.flush();
      var departments = departments(reportId, scope);
      long total = departments.stream().mapToLong(Department::count).sum();
      if (!clock.instant().isBefore(expiresAt.toInstant())) throw new IllegalStateException("取数超时，请重新查询");
      // 最后一次单文档写入发布报告。提前退出的部分成员没有可读的报告头，并有独立 TTL。
      reports.insertOne(new Document("_id", reportId).append("metric", metric).append("actorId", actorId)
          .append("scope", scope.name()).append("month", month.toString()).append("zoneId", ZONE.getId())
          .append("asOf", Date.from(asOf)).append("total", total).append("expiresAt", expiresAt));
      return new Summary(reportId, metric, month.toString(), ZONE.getId(), asOf, scope, total, departments);
    } catch (RuntimeException ex) {
      try {
        reports.deleteOne(eq("_id", reportId));
        members.deleteMany(eq("reportId", reportId));
      } catch (RuntimeException cleanup) {
        ex.addSuppressed(cleanup);
      }
      throw ex;
    }
  }

  private List<Department> departments(String reportId, Scope scope) {
    var counts = new TreeMap<String, Long>();
    for (var row : members.aggregate(List.of(match(eq("reportId", reportId)),
        group("$organizationId", Accumulators.sum("count", 1L)))).allowDiskUse(true)) {
      counts.put(row.getString("_id"), row.get("count", Number.class).longValue());
    }
    var names = new TreeMap<String, String>();
    if (scope == Scope.COMPANY) {
      for (var org : directory.allOrganizations()) {
        names.put(org.id(), org.displayName());
        counts.putIfAbsent(org.id(), 0L);
      }
    } else {
      for (var org : counts.keySet())
        directory.findOrganization(org).map(Organization::displayName).ifPresent(name -> names.put(org, name));
    }
    return counts.entrySet().stream().map(entry -> new Department(entry.getKey(),
        names.getOrDefault(entry.getKey(), entry.getKey()), entry.getValue())).toList();
  }

  @Override
  public EvidencePage evidence(String metric, String reportId, String organizationId, String cursor,
                               int limit, String actorId, Scope scope) {
    var provider = provider(metric);
    requireReader(actorId, scope);
    if (limit < 1 || limit > 100) throw new IllegalArgumentException("每页条数须为 1 至 100");
    var header = reports.find(and(eq("_id", reportId), eq("metric", metric), eq("actorId", actorId),
        eq("scope", scope.name()), gt("expiresAt", Date.from(clock.instant())))).projection(include("expiresAt")).first();
    if (header == null) throw new Missing();
    var page = eq("reportId", reportId);
    if (organizationId != null) page = and(page, eq("organizationId", organizationId));
    if (cursor != null) {
      if (!ObjectId.isValid(cursor)) throw new IllegalArgumentException("分页游标无效");
      var anchor = members.find(and(page, eq("_id", new ObjectId(cursor)))).projection(include("sourceId")).first();
      if (anchor == null) throw new IllegalArgumentException("分页游标与本次查询不符");
      page = and(page, gt("sourceId", anchor.getString("sourceId")));
    }
    var rows = members.find(page).sort(com.mongodb.client.model.Sorts.ascending("sourceId"))
        .projection(include("sourceId", "organizationId", "version")).limit(limit + 1).into(new ArrayList<>());
    var selected = rows.subList(0, Math.min(rows.size(), limit));
    var references = selected.stream().map(row -> new Reference(row.getString("sourceId"),
        row.getString("organizationId"), row.getLong("version"))).toList();
    var items = provider.evidence(references);
    if (items.size() != references.size()) throw new IllegalStateException("无法读取全部统计证据");
    if (!clock.instant().isBefore(header.getDate("expiresAt").toInstant())) throw new Missing();
    var next = rows.size() > limit ? selected.getLast().getObjectId("_id").toHexString() : null;
    return new EvidencePage(List.copyOf(items), next);
  }

  private MonthlyMetricProvider provider(String metric) {
    if (metric == null || !providers.containsKey(metric)) throw new Missing();
    return providers.get(metric);
  }

  private static void requireReader(String actorId, Scope scope) {
    if (actorId == null || actorId.isBlank() || scope == null)
      throw new IllegalArgumentException("缺少指标查询主体或范围");
  }

  private final class MemberWriter implements Consumer<Reference> {
    private final String reportId;
    private final Date expiresAt;
    private final List<Document> batch = new ArrayList<>(BATCH);

    MemberWriter(String reportId, Date expiresAt) {
      this.reportId = reportId;
      this.expiresAt = expiresAt;
    }

    @Override
    public void accept(Reference ref) {
      batch.add(new Document("reportId", reportId).append("sourceId", ref.sourceId())
          .append("organizationId", ref.organizationId()).append("version", ref.version())
          .append("expiresAt", expiresAt));
      if (batch.size() == BATCH) flush();
    }

    void flush() {
      if (batch.isEmpty()) return;
      members.insertMany(batch);
      batch.clear();
    }
  }
}
