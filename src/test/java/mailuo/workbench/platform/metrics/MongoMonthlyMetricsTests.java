package mailuo.workbench.platform.metrics;

import static com.mongodb.client.model.Filters.eq;
import static org.junit.jupiter.api.Assertions.*;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Updates;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import mailuo.workbench.platform.directory.adapter.out.mongo.MongoDirectory;
import mailuo.workbench.platform.metrics.adapter.out.mongo.MongoMonthlyMetrics;
import mailuo.workbench.platform.metrics.api.MonthlyMetricProvider;
import mailuo.workbench.platform.metrics.api.MonthlyMetrics;
import mailuo.workbench.platform.metrics.api.MonthlyMetrics.Department;
import mailuo.workbench.platform.metrics.api.MonthlyMetrics.Missing;
import mailuo.workbench.platform.metrics.api.MonthlyMetrics.Scope;
import mailuo.workbench.platform.task.adapter.out.mongo.MongoTaskCompletions;
import mailuo.workbench.platform.task.adapter.out.mongo.MongoTaskCompletions.CompletedTask;
import mailuo.workbench.platform.task.adapter.out.mongo.MongoWorkTasks;
import mailuo.workbench.platform.task.domain.WorkTask;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named = "MAILUO_DIRECTORY_TEST_MONGO", matches = ".+")
class MongoMonthlyMetricsTests {
  private static final String METRIC = "task-completions";
  private static final String COMPANY = "enterprise:operating-reports";
  private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
  private final YearMonth month = YearMonth.now(SHANGHAI);
  private final Instant start = month.atDay(1).atStartOfDay(SHANGHAI).toInstant();
  private final Instant end = month.plusMonths(1).atDay(1).atStartOfDay(SHANGHAI).toInstant();
  // 上海已跨月，UTC 仍为上月。测试库 TTL 使用真实时间，报告的截止时刻选在未来。
  private final Instant asOf = end.plusSeconds(60);
  private final Clock clock = Clock.fixed(asOf, ZoneOffset.UTC);
  private MongoClient client;
  private MongoDatabase db;
  private MongoDirectory directory;
  private MongoWorkTasks tasks;
  private MongoTaskCompletions provider;
  private MongoMonthlyMetrics reports;

  @BeforeEach
  void openIsolatedDatabase() {
    client = MongoClients.create(System.getenv("MAILUO_DIRECTORY_TEST_MONGO"));
    db = client.getDatabase("mailuo_qa_metrics_" + UUID.randomUUID().toString().replace("-", ""));
    directory = new MongoDirectory(db);
    directory.ensureOrganization("a", "甲部", null);
    directory.ensureOrganization("b", "乙部", null);
    directory.ensureOrganization("z", "零项部门", null);
    tasks = new MongoWorkTasks(db);
    provider = new MongoTaskCompletions(db);
    provider.initializeIndexes();
    reports = new MongoMonthlyMetrics(db, List.of(provider), directory, clock);
    reports.initializeIndexes();
  }

  @AfterEach
  void closeIsolatedDatabase() {
    try { db.drop(); } finally { client.close(); }
  }

  private WorkTask finish(String id, String owner, String org, Instant when) {
    var task = tasks.create(WorkTask.create(id, id, null, "writer", owner, org, when.minusSeconds(10)));
    var done = task.complete("delegate", when);
    tasks.saveChange(done, task.version());
    return done;
  }

  @Test
  void usesShanghaiCompletionBoundariesAndFinalOwnerAndOrganizationFromExistingTaskRecords() {
    var old = tasks.create(WorkTask.create("001", "移交后的订单", null, "former", "former", "a", start.minusSeconds(4)));
    var transferred = old.transfer("former", "employee", start.minusSeconds(3));
    tasks.saveChange(transferred, old.version());
    var moved = transferred.move("leader", "b", start.minusSeconds(2));
    tasks.saveChange(moved, transferred.version());
    tasks.saveChange(moved.complete("delegate", start), moved.version());
    finish("002", "employee", "b", end.minusMillis(1));
    finish("003", "former", "a", start.plusMillis(1));
    finish("before", "employee", "b", start.minusMillis(1));
    finish("next", "employee", "b", end);
    finish("at-cutoff", "employee", "b", asOf);
    finish("after-cutoff", "employee", "b", asOf.plusMillis(1));
    tasks.create(WorkTask.create("open", "办理中", null, "employee", "employee", "b", start));

    var company = reports.query(METRIC, month, COMPANY, Scope.COMPANY);
    assertEquals(3, company.total());
    assertEquals(List.of(new Department("a", "甲部", 1), new Department("b", "乙部", 2),
        new Department("z", "零项部门", 0)), company.departments());
    var mine = reports.query(METRIC, month, "employee", Scope.SELF);
    assertEquals(2, mine.total());
    assertEquals(List.of(new Department("b", "乙部", 2)), mine.departments());
    assertEquals(1, reports.query(METRIC, month, "former", Scope.SELF).total());
    var delegate = reports.query(METRIC, month, "delegate", Scope.SELF);
    assertEquals(0, delegate.total());
    assertTrue(delegate.departments().isEmpty());
    var now = reports.query(METRIC, null, "employee", Scope.SELF);
    assertEquals(month.plusMonths(1).toString(), now.month());
    assertEquals("Asia/Shanghai", now.zoneId());
    assertEquals(asOf, now.asOf());
    assertEquals(2, now.total());

    var page = reports.evidence(METRIC, mine.reportId(), "b", null, 1, "employee", Scope.SELF);
    assertEquals(List.of(new CompletedTask("001", "移交后的订单", "employee", "b", start, 4)), page.items());
    assertNotNull(page.nextCursor());
    finish("001a", "employee", "b", start.plusSeconds(5));
    var next = reports.evidence(METRIC, mine.reportId(), "b", page.nextCursor(), 1, "employee", Scope.SELF);
    assertEquals("002", ((CompletedTask) next.items().getFirst()).taskId());
    assertNull(next.nextCursor());
    assertEquals(3, reports.query(METRIC, month, "employee", Scope.SELF).total());
    assertTrue(reports.evidence(METRIC, mine.reportId(), "a", null, 100, "employee", Scope.SELF).items().isEmpty());
    assertThrows(IllegalArgumentException.class, () -> reports.evidence(METRIC, mine.reportId(), "a",
        page.nextCursor(), 1, "employee", Scope.SELF));
    assertThrows(IllegalArgumentException.class, () -> reports.evidence(METRIC, company.reportId(), null,
        page.nextCursor(), 1, COMPANY, Scope.COMPANY));
  }

  @Test
  void checksBoundReaderMetricExpiryAndSourceVersionAndInstallsIndexes() {
    finish("only", "employee", "a", start);
    var id = reports.query(METRIC, month, COMPANY, Scope.COMPANY).reportId();
    assertThrows(Missing.class, () -> reports.evidence(METRIC, id, null, null, 25, COMPANY, Scope.SELF));
    assertThrows(Missing.class, () -> reports.evidence(METRIC, id, null, null, 25, "other", Scope.COMPANY));
    assertThrows(Missing.class, () -> reports.evidence("unknown", id, null, null, 25, COMPANY, Scope.COMPANY));
    assertThrows(IllegalArgumentException.class, () -> reports.evidence(METRIC, id, null, null, 101, COMPANY, Scope.COMPANY));
    assertThrows(IllegalArgumentException.class, () -> reports.evidence(METRIC, id, null, "bogus", 1, COMPANY, Scope.COMPANY));
    assertThrows(IllegalArgumentException.class, () -> reports.query(METRIC, YearMonth.of(0, 6), COMPANY, Scope.COMPANY));
    var expired = new MongoMonthlyMetrics(db, List.of(provider), directory, Clock.offset(clock, Duration.ofDays(1)));
    assertThrows(Missing.class, () -> expired.evidence(METRIC, id, null, null, 1, COMPANY, Scope.COMPANY));
    for (var name : List.of("metric_reports", "metric_report_members")) {
      var indexes = db.getCollection(name).listIndexes().into(new ArrayList<>());
      assertTrue(indexes.stream().anyMatch(index -> index.get("key", Document.class).containsKey("expiresAt")
          && index.get("expireAfterSeconds", Number.class).longValue() == 0));
    }
    var indexes = db.getCollection("work_tasks").listIndexes().into(new ArrayList<>());
    assertEquals(2, indexes.stream().filter(index -> index.containsKey("partialFilterExpression")
        && index.get("key", Document.class).containsKey("completedAt")).count());
    var stored = db.getCollection("metric_report_members").find(eq("reportId", id)).first();
    assertEquals(java.util.Set.of("_id", "reportId", "sourceId", "organizationId", "version", "expiresAt"), stored.keySet());
    assertEquals(Date.from(asOf.plus(Duration.ofDays(1))), stored.getDate("expiresAt"));
    db.getCollection("work_tasks").updateOne(eq("_id", "only"), Updates.inc("version", 1));
    assertThrows(IllegalStateException.class, () -> reports.evidence(METRIC, id, null, null, 1, COMPANY, Scope.COMPANY));
  }

  @Test
  void addingAnotherProviderReusesSummaryAndEvidencePaging() {
    record Invoice(String invoiceId, long revision) implements MonthlyMetrics.Evidence {}
    MonthlyMetricProvider invoices = new MonthlyMetricProvider() {
      public String code() { return "test-invoices"; }
      public void select(Period period, String ownerId, Consumer<Reference> selected) {
        assertEquals("reviewer", ownerId);
        assertEquals(start, period.startInclusive());
        selected.accept(new Reference("invoice-2", "a", 3));
        selected.accept(new Reference("invoice-1", "a", 2));
      }
      public List<Invoice> evidence(List<Reference> references) {
        return references.stream().map(ref -> new Invoice(ref.sourceId(), ref.version())).toList();
      }
    };
    var service = new MongoMonthlyMetrics(db, List.of(provider, invoices), directory, clock);
    var summary = service.query(invoices.code(), month, "reviewer", Scope.SELF);
    assertEquals(List.of(new Department("a", "甲部", 2)), summary.departments());
    assertEquals(2, summary.total());
    var page = service.evidence(invoices.code(), summary.reportId(), "a", null, 1, "reviewer", Scope.SELF);
    assertEquals(List.of(new Invoice("invoice-1", 2)), page.items());
    assertNotNull(page.nextCursor());
    var next = service.evidence(invoices.code(), summary.reportId(), "a", page.nextCursor(), 1, "reviewer", Scope.SELF);
    assertEquals(List.of(new Invoice("invoice-2", 3)), next.items());
    assertNull(next.nextCursor());
    assertThrows(Missing.class, () -> service.evidence(METRIC, summary.reportId(), "a", null, 1, "reviewer", Scope.SELF));
  }

  @Test
  void partialBuildCannotBeReadAndRemovesAlreadyFlushedBatches() {
    var collection = db.getCollection("metric_report_members");
    MonthlyMetricProvider broken = new MonthlyMetricProvider() {
      public String code() { return "broken"; }
      public void select(Period period, String ownerId, Consumer<Reference> selected) {
        for (int i = 0; i < 513; i++) selected.accept(new Reference("r" + i, "a", 1));
        var partial = collection.find().first().getString("reportId");
        assertEquals(512, collection.countDocuments(eq("reportId", partial)));
        assertThrows(Missing.class, () -> reports.evidence(code(), partial, null, null, 5, COMPANY, Scope.COMPANY));
        throw new IllegalStateException("业务来源中断");
      }
      public List<MonthlyMetrics.Evidence> evidence(List<Reference> references) { throw new AssertionError(); }
    };
    reports = new MongoMonthlyMetrics(db, List.of(provider, broken), directory, clock);
    var complete = reports.query(METRIC, month, COMPANY, Scope.COMPANY);
    assertThrows(Missing.class, () -> reports.evidence("broken", complete.reportId(), null, null, 1, COMPANY, Scope.COMPANY));
    assertThrows(IllegalStateException.class, () -> reports.query("broken", month, COMPANY, Scope.COMPANY));
    assertEquals(0, collection.countDocuments());
    assertEquals(1, db.getCollection("metric_reports").countDocuments());
  }
}
