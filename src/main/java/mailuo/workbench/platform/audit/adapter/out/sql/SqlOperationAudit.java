package mailuo.workbench.platform.audit.adapter.out.sql;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import mailuo.workbench.platform.audit.api.OperationEvent;
import mailuo.workbench.platform.audit.port.out.OperationAuditStore;
import mailuo.workbench.platform.persistence.api.RelationalDatabase;

public final class SqlOperationAudit implements OperationAuditStore {
  private final RelationalDatabase db;

  public SqlOperationAudit(RelationalDatabase db) {
    this.db = db;
  }

  public boolean loginLimited(String address, String username) {
    return db.transaction(
        c -> {
          try (var q =
              c.prepareStatement(
                  "select count(*) from operation_audit where action='/api/v1/auth/login' and"
                      + " result=401 and client_address=? and lower(request_data->>'username')=?"
                      + " and occurred_at>now()-interval '15 minutes'")) {
            q.setString(1, address);
            q.setString(2, username == null ? "" : username.strip().toLowerCase(Locale.ROOT));
            try (var rs = q.executeQuery()) {
              rs.next();
              return rs.getLong(1) >= 10;
            }
          }
        });
  }

  public void start(
      UUID id,
      String actor,
      String method,
      String action,
      String object,
      String before,
      String request,
      String address) {
    db.transaction(
        c -> {
          try (var q =
              c.prepareStatement(
                  "insert into"
                      + " operation_audit(id,actor_id,method,action,object_id,before_data,request_data,client_address)"
                      + " values(?,?,?,?,?,?::jsonb,?::jsonb,?)")) {
            q.setObject(1, id);
            q.setString(2, actor);
            q.setString(3, method);
            q.setString(4, action);
            q.setString(5, object);
            q.setString(6, before);
            q.setString(7, request);
            q.setString(8, address);
            q.executeUpdate();
          }
          return null;
        });
  }

  public void finish(UUID id, String actor, int result, String after) {
    db.transaction(
        c -> {
          try (var q =
              c.prepareStatement(
                  "update operation_audit set"
                      + " actor_id=coalesce(?,actor_id),result=?,after_data=?::jsonb,completed_at=now(),outcome=?"
                      + " where id=?")) {
            q.setString(1, actor);
            q.setInt(2, result);
            q.setString(3, after);
            q.setString(4, result < 400 ? "SUCCEEDED" : "REJECTED");
            q.setObject(5, id);
            q.executeUpdate();
          }
          return null;
        });
  }

  public List<OperationEvent> search(
      String actor,
      String object,
      String action,
      Instant from,
      Instant until,
      int offset,
      int limit) {
    if (offset < 0 || offset > 1000000 || limit < 1 || limit > 100)
      throw new IllegalArgumentException("分页范围无效");
    return db.transaction(
        c -> {
          var sql =
              "select * from operation_audit where (?::text is null or actor_id=?) and (?::text is"
                  + " null or object_id=?) and (?::text is null or action=?) and (?::timestamptz is"
                  + " null or occurred_at>=?) and (?::timestamptz is null or occurred_at<?) order"
                  + " by occurred_at desc,id desc limit ? offset ?";
          var result = new ArrayList<OperationEvent>();
          try (var q = c.prepareStatement(sql)) {
            q.setString(1, actor);
            q.setString(2, actor);
            q.setString(3, object);
            q.setString(4, object);
            q.setString(5, action);
            q.setString(6, action);
            q.setTimestamp(7, from == null ? null : Timestamp.from(from));
            q.setTimestamp(8, from == null ? null : Timestamp.from(from));
            q.setTimestamp(9, until == null ? null : Timestamp.from(until));
            q.setTimestamp(10, until == null ? null : Timestamp.from(until));
            q.setInt(11, limit);
            q.setInt(12, offset);
            try (var rs = q.executeQuery()) {
              while (rs.next()) {
                result.add(event(rs));
              }
            }
          }
          return result;
        });
  }

  private static OperationEvent event(java.sql.ResultSet rs) throws java.sql.SQLException {
    var completed = rs.getTimestamp("completed_at");
    return new OperationEvent(
        rs.getObject("id", UUID.class),
        rs.getString("actor_id"),
        rs.getTimestamp("occurred_at").toInstant(),
        completed == null ? null : completed.toInstant(),
        rs.getString("method"),
        rs.getString("action"),
        rs.getString("object_id"),
        (Integer) rs.getObject("result"),
        rs.getString("before_data"),
        rs.getString("after_data"),
        rs.getString("request_data"),
        rs.getString("client_address"),
        rs.getString("outcome"));
  }

  public java.util.Optional<OperationEvent> byId(UUID id) {
    return db.transaction(
        c -> {
          try (var q = c.prepareStatement("select * from operation_audit where id=?")) {
            q.setObject(1, id);
            try (var rs = q.executeQuery()) {
              return rs.next() ? java.util.Optional.of(event(rs)) : java.util.Optional.empty();
            }
          }
        });
  }
}
