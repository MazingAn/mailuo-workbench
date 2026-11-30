package mailuo.workbench.ai.modelgateway.adapter.out.sql;

import java.math.BigDecimal;
import java.sql.*;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import mailuo.workbench.ai.modelgateway.api.ModelAccounting.*;
import mailuo.workbench.ai.modelgateway.domain.ModelRoute;
import mailuo.workbench.platform.identity.api.AccessDenied;

final class SqlDesktopCalls {
  private SqlDesktopCalls() {}
  static Optional<Reservation> prior(Connection c,String person,String scope,DirectRequest request) throws SQLException {
    try (var q = c.prepareStatement("""
        select d.call_id,d.object_scope,d.route_version,d.input_bytes,d.message_count,m.route_id,m.state
        from model_desktop_calls d join model_calls m on m.id=d.call_id where d.person_id=? and d.request_id=?
        """)) {
      q.setString(1,person); q.setObject(2,request.requestId());
      try (var rs = q.executeQuery()) {
        if (rs.next()) {
          if (!scope.equals(rs.getString("object_scope")) || !request.routeId().equals(rs.getString("route_id"))
              || request.routeVersion() != rs.getLong("route_version") || request.inputBytes() != rs.getLong("input_bytes")
              || request.messageCount() != rs.getInt("message_count"))
            throw new IllegalStateException("本次桌面调用编号已用于其他请求");
          return Optional.of(new Reservation(rs.getObject("call_id",UUID.class),rs.getString("state"),true));
        }
      }
    }
    return Optional.empty();
  }
  static Reservation reserve(Connection c,String person,String scope,DirectRequest request,ModelRoute route,
      long tokens,boolean admin,boolean priced) throws SQLException {
    try (var lock = c.prepareStatement("select pg_advisory_xact_lock(hashtextextended(?,1))")) {
      lock.setString(1,person + "|" + request.requestId());
      lock.execute();
    }
    var previous = prior(c,person,scope,request);
    if (previous.isPresent()) return previous.get();
    try (var q = c.prepareStatement("select 1 from model_routes where id=? and enabled and version=? for share")) {
      q.setString(1,route.id()); q.setLong(2,route.version());
      try (var rs = q.executeQuery()) {
        if (!rs.next()) throw new IllegalStateException("模型路由已变化，请重新领取连接");
      }
    }
    var id = SqlModelStore.reservePersonal(c,person,route,tokens,admin,PersonalWork.CONTRACT);
    try (var q = c.prepareStatement("""
        insert into model_desktop_calls(call_id,person_id,request_id,object_scope,route_version,input_bytes,
                                       message_count,input_price,output_price) values(?,?,?,?,?,?,?,?,?)
        """)) {
      q.setObject(1,id); q.setString(2,person); q.setObject(3,request.requestId()); q.setString(4,scope);
      q.setLong(5,route.version()); q.setLong(6,request.inputBytes()); q.setInt(7,request.messageCount());
      q.setBigDecimal(8,priced ? route.inputPrice() : null); q.setBigDecimal(9,priced ? route.outputPrice() : null);
      q.executeUpdate();
    }
    return new Reservation(id,"STARTED",false);
  }

  static void finish(Connection c,String person,String scope,UUID callId,Receipt receipt) throws SQLException {
    BigDecimal cost = null;
    boolean reported = receipt.inputTokens() != null;
    try (var q = c.prepareStatement("""
        select m.state,m.input_tokens,m.output_tokens,d.response_id,d.input_price,d.output_price
        from model_calls m join model_desktop_calls d on d.call_id=m.id
        where m.id=? and d.person_id=? and d.object_scope=? for update of m,d
        """)) {
      q.setObject(1,callId); q.setString(2,person); q.setString(3,scope);
      try (var rs = q.executeQuery()) {
        if (!rs.next()) throw new AccessDenied();
        if (!"STARTED".equals(rs.getString("state"))) {
          if (receipt.state().equals(rs.getString("state")) && Objects.equals(receipt.inputTokens(),rs.getObject("input_tokens",Long.class))
              && Objects.equals(receipt.outputTokens(),rs.getObject("output_tokens",Long.class))
              && Objects.equals(receipt.responseId(),rs.getString("response_id"))) return;
          throw new IllegalStateException("此次桌面调用已收到其他回执");
        }
        if (reported && rs.getBigDecimal("input_price") != null)
          cost = rs.getBigDecimal("input_price").multiply(BigDecimal.valueOf(receipt.inputTokens()))
              .add(rs.getBigDecimal("output_price").multiply(BigDecimal.valueOf(receipt.outputTokens()))).movePointLeft(6);
      }
    }
    try (var q = c.prepareStatement("""
        update model_calls set state=?,completed_at=now(),input_tokens=?,output_tokens=?,reported=?,cost=? where id=?
        """)) {
      q.setString(1,receipt.state()); q.setObject(2,receipt.inputTokens()); q.setObject(3,receipt.outputTokens());
      q.setBoolean(4,reported); q.setBigDecimal(5,cost); q.setObject(6,callId);
      q.executeUpdate();
    }
    try (var q = c.prepareStatement("update model_desktop_calls set response_id=? where call_id=?")) {
      q.setString(1,receipt.responseId()); q.setObject(2,callId); q.executeUpdate();
    }
  }
}
