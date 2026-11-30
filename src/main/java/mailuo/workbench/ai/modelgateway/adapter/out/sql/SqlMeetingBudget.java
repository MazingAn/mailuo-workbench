package mailuo.workbench.ai.modelgateway.adapter.out.sql;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.Map;
import java.util.UUID;
import mailuo.workbench.ai.modelgateway.api.MeetingBudget.*;
import mailuo.workbench.ai.modelgateway.api.MeetingInference.Operation;
import mailuo.workbench.ai.modelgateway.api.ModelExecution;
import mailuo.workbench.ai.modelgateway.domain.ModelRoute;
import mailuo.workbench.ai.modelgateway.port.out.MeetingBudgetStore;
import mailuo.workbench.platform.persistence.api.RelationalDatabase;

public final class SqlMeetingBudget implements MeetingBudgetStore {
  private static final String TODAY = "occurred_at >= (date_trunc('day', now() at time zone 'Asia/Shanghai') at time zone 'Asia/Shanghai')";
  private final RelationalDatabase db;
  public SqlMeetingBudget(RelationalDatabase db) { this.db = db; }

  // 行锁覆盖检查额度、登记预留以及管理员修改。每次供应商尝试创建独立账目。
  static UUID reserve(RelationalDatabase db, String person, ModelRoute route, Operation operation, long tokens) {
    return db.transaction(c -> {
      var settings = settings(c, true);
      long remaining, held;
      try (var q = c.createStatement(); var rows = q.executeQuery("""
          select coalesce(sum(input_tokens + output_tokens) filter (where reported), 0),
                 coalesce(sum(reserved_tokens) filter (where not reported), 0)
          from model_calls where meeting_operation is not null and
          """ + TODAY)) {
        rows.next();
        held = rows.getLong(2);
        remaining = Math.max(0, settings.dailyLimit() - rows.getLong(1) - held);
      }
      if (tokens > remaining)
        throw new ModelExecution.Blocked(ModelExecution.Block.DAILY_QUOTA,
            "本次会议模型调用需预留 %d Token，今日会议预算可用 %d Token（在途及待核实占用 %d）。可稍后重试或联系管理员调整会议预算。"
                .formatted(tokens, remaining, held));
      var id = UUID.randomUUID();
      try (var q = c.prepareStatement("""
          insert into model_calls(id,person_id,route_id,state,reserved_tokens,currency,meeting_operation)
          values (?,?,?,'STARTED',?,?,?)
          """)) {
        q.setObject(1, id);
        q.setString(2, person);
        q.setString(3, route.id());
        q.setLong(4, tokens);
        q.setString(5, route.currency());
        q.setString(6, operation.name());
        q.executeUpdate();
      }
      return id;
    });
  }

  private static Settings settings(Connection c, boolean lock) throws SQLException {
    String sql = "select daily_limit,warning_percent,version from meeting_model_budget where singleton";
    try (var q = c.createStatement(); var rows = q.executeQuery(lock ? sql + " for update" : sql)) {
      if (!rows.next()) throw new IllegalStateException("会议预算尚未初始化");
      return new Settings(rows.getLong(1),rows.getInt(2),rows.getLong(3));
    }
  }

  public Snapshot read(boolean canManage) {
    return db.transaction(c -> {
      c.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
      return snapshot(c, settings(c, false), canManage);
    });
  }
  public Snapshot update(Settings proposed) {
    return db.transaction(c -> {
      try (var q = c.prepareStatement("""
          update meeting_model_budget set daily_limit=?,warning_percent=?,version=version+1
          where singleton and version=?
          """)) {
        q.setLong(1,proposed.dailyLimit());
        q.setInt(2,proposed.warningPercent());
        q.setLong(3,proposed.version());
        if (q.executeUpdate() != 1) throw new IllegalStateException("会议预算已变更，请刷新后重试");
      }
      return snapshot(c, settings(c, false), true);
    });
  }

  private static Snapshot snapshot(Connection c, Settings settings, boolean canManage) throws SQLException {
    var byOperation = new EnumMap<Operation,Totals>(Operation.class);
    for (var operation : Operation.values()) byOperation.put(operation, new Totals(0,0,0,0));
    long input = 0, output = 0, held = 0, calls = 0, pending = 0;
    try (var q = c.createStatement(); var rows = q.executeQuery("""
        select meeting_operation,count(*),
               coalesce(sum(input_tokens) filter (where reported),0),
               coalesce(sum(output_tokens) filter (where reported),0),
               coalesce(sum(reserved_tokens) filter (where not reported),0),
               count(*) filter (where not reported)
        from model_calls where meeting_operation is not null and
        """ + TODAY + " group by meeting_operation")) {
      while (rows.next()) {
        var totals = new Totals(rows.getLong(2),rows.getLong(3),rows.getLong(4),rows.getLong(5));
        byOperation.put(Operation.valueOf(rows.getString(1)),totals);
        calls += totals.calls();
        input += totals.inputTokens();
        output += totals.outputTokens();
        held += totals.heldTokens();
        pending += rows.getLong(6);
      }
    }
    long remaining = Math.max(0, settings.dailyLimit() - input - output - held);
    long warningTokens = Math.ceilDiv(settings.dailyLimit() * settings.warningPercent(), 100L);
    boolean warning = settings.dailyLimit() - remaining >= warningTokens;
    String status = remaining == 0 ? "EXHAUSTED" : warning ? "WARNING" : "NORMAL";
    try (var q = c.createStatement(); var rows = q.executeQuery("""
        select (now() at time zone 'Asia/Shanghai')::date,count(*),coalesce(sum(audio_ms),0)
        from meeting_asr_usage where
        """ + TODAY)) {
      rows.next();
      return new Snapshot(rows.getObject(1, LocalDate.class), settings.dailyLimit(), settings.warningPercent(),
          settings.version(), input, output, held, remaining, calls, pending, rows.getLong(2),
          rows.getLong(3), status, canManage, Map.copyOf(byOperation));
    }
  }

  public void recordAsr(UUID scope, UUID chunkId, long audioMs) {
    db.transaction(c -> {
      try (var q = c.prepareStatement("""
          insert into meeting_asr_usage(scope,chunk_id,audio_ms) values(?,?,?)
          on conflict(scope,chunk_id) do nothing
          """)) {
        q.setObject(1,scope);
        q.setObject(2,chunkId);
        q.setLong(3,audioMs);
        q.executeUpdate();
      }
      return null;
    });
  }
}
