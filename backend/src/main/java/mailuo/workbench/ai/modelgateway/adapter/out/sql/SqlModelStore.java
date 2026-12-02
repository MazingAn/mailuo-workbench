package mailuo.workbench.ai.modelgateway.adapter.out.sql;
import mailuo.workbench.ai.modelgateway.api.ModelExecution;
import mailuo.workbench.ai.modelgateway.api.ModelAccounting.*;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.*;
import javax.crypto.Cipher;
import javax.crypto.spec.*;
import mailuo.workbench.ai.modelgateway.domain.ModelRoute;
import mailuo.workbench.ai.modelgateway.port.out.ModelStore;
import mailuo.workbench.platform.persistence.api.RelationalDatabase;

/** 凭据在库中使用 AES-GCM，主密钥由工作站配置提供，列表响应另行脱敏。 */
public final class SqlModelStore implements ModelStore {
  private final RelationalDatabase db;
  private final byte[] key;

  public SqlModelStore(RelationalDatabase db, String masterKey) {
    this.db = db;
    try {
      key = Base64.getDecoder().decode(masterKey);
    } catch (IllegalArgumentException e) {
      throw new IllegalArgumentException("模型主密钥须为 Base64");
    }
    if (key.length != 32) throw new IllegalArgumentException("模型主密钥须为 32 字节");
  }

  private String encrypt(String text) {
    if (text == null || text.isEmpty()) return "";
    try {
      byte[] iv = new byte[12];
      new SecureRandom().nextBytes(iv);
      var cipher = Cipher.getInstance("AES/GCM/NoPadding");
      cipher.init(
          Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
      var bytes = cipher.doFinal(text.getBytes(StandardCharsets.UTF_8));
      return Base64.getEncoder().encodeToString(iv)
          + "."
          + Base64.getEncoder().encodeToString(bytes);
    } catch (Exception e) {
      throw new IllegalStateException("无法加密模型凭据", e);
    }
  }

  private String decrypt(String text) {
    if (text.isEmpty()) return "";
    try {
      var parts = text.split("\\.");
      var cipher = Cipher.getInstance("AES/GCM/NoPadding");
      cipher.init(
          Cipher.DECRYPT_MODE,
          new SecretKeySpec(key, "AES"),
          new GCMParameterSpec(128, Base64.getDecoder().decode(parts[0])));
      return new String(
          cipher.doFinal(Base64.getDecoder().decode(parts[1])), StandardCharsets.UTF_8);
    } catch (Exception e) {
      throw new IllegalStateException("模型凭据无法解密，请检查工作站主密钥", e);
    }
  }

  public List<ModelRoute> routes() {
    return db.transaction(
        c -> {
          var routes = new ArrayList<ModelRoute>();
          try (var q = c.prepareStatement("select * from model_routes order by name,id");
              var rs = q.executeQuery()) {
            while (rs.next())
              routes.add(
                  new ModelRoute(
                      rs.getString("id"),
                      rs.getString("name"),
                      rs.getString("base_url"),
                      rs.getString("model_name"),
                      decrypt(rs.getString("api_key")),
                      rs.getBoolean("enabled"),
                      rs.getLong("version"),
                      rs.getBigDecimal("input_price"),
                      rs.getBigDecimal("output_price"),
                      rs.getString("currency"),
                      rs.getInt("max_output")));
          }
          return routes;
        });
  }

  @Override public Optional<String> defaultRoute() {
    return db.transaction(connection -> {
      try (var query = connection.prepareStatement("select route_id from model_default_route where singleton");
           var rows = query.executeQuery()) {
        return rows.next() ? Optional.of(rows.getString(1)) : Optional.empty();
      }
    });
  }

  @Override public void selectDefault(String routeId) {
    db.transaction(connection -> {
      try (var update = connection.prepareStatement(
          "insert into model_default_route(singleton, route_id) values (true, ?) "
              + "on conflict (singleton) do update set route_id=excluded.route_id")) {
        update.setString(1, routeId);
        update.executeUpdate();
        return null;
      }
    });
  }

  public void save(ModelRoute route) {
    db.transaction(
        c -> {
          String secret = route.apiKey();
          if (secret == null) {
            try (var existing = c.prepareStatement("select api_key from model_routes where id=?")) {
              existing.setString(1, route.id());
              try (var rs = existing.executeQuery()) {
                secret = rs.next() ? rs.getString(1) : "";
              }
            }
          } else secret = encrypt(secret);
          String sql =
              route.version() == 0
                  ? "insert into"
                        + " model_routes(name,base_url,model_name,api_key,enabled,input_price,output_price,currency,max_output,version,id)"
                        + " values(?,?,?,?,?,?,?,?,?,1,?)"
                  : "update model_routes set"
                        + " name=?,base_url=?,model_name=?,api_key=?,enabled=?,input_price=?,output_price=?,currency=?,max_output=?,version=version+1"
                        + " where id=? and version=?";
          try (var q = c.prepareStatement(sql)) {
            q.setString(1, route.name());
            q.setString(2, route.baseUrl());
            q.setString(3, route.model());
            q.setString(4, secret);
            q.setBoolean(5, route.enabled());
            q.setBigDecimal(6, route.inputPrice());
            q.setBigDecimal(7, route.outputPrice());
            q.setString(8, route.currency());
            q.setInt(9, route.maxOutput());
            q.setString(10, route.id());
            if (route.version() > 0) q.setLong(11, route.version());
            if (q.executeUpdate() != 1) throw new IllegalStateException("模型配置已变化，请重新读取");
          }
          return null;
        });
  }

  @Override public List<DailyQuota> personalQuotas(String personId) {
    return db.transaction(c -> {
      var result = new ArrayList<DailyQuota>();
      try (var q = c.prepareStatement("""
          select a.route_id, r.name, a.daily_limit,
                 coalesce(sum(c.input_tokens + c.output_tokens) filter (where c.reported), 0),
                 coalesce(sum(c.reserved_tokens) filter (where not c.reported), 0)
            from model_allowances a join model_routes r on r.id = a.route_id
            left join model_calls c on c.person_id = a.person_id and c.route_id = a.route_id
              and c.meeting_operation is null and c.occurred_at >=
                (date_trunc('day', now() at time zone 'Asia/Shanghai') at time zone 'Asia/Shanghai')
           where a.person_id = ? and a.enabled and r.enabled
           group by a.route_id, r.name, a.daily_limit order by r.name, a.route_id
          """)) {
        q.setString(1, personId);
        try (var rows = q.executeQuery()) {
          while (rows.next()) result.add(new DailyQuota(rows.getString(1), rows.getString(2),
              rows.getLong(3), rows.getLong(4), rows.getLong(5)));
        }
      }
      return List.copyOf(result);
    });
  }

  public List<Allowance> allowances(String personId) {
    return db.transaction(
        c -> {
          var result = new ArrayList<Allowance>();
          try (var q =
              c.prepareStatement(
                  "select * from model_allowances where person_id=? order by route_id")) {
            q.setString(1, personId);
            try (var rs = q.executeQuery()) {
              while (rs.next())
                result.add(
                    new Allowance(
                        personId,
                        rs.getString("route_id"),
                        rs.getLong("daily_limit"),
                        rs.getBoolean("enabled")));
            }
          }
          return result;
        });
  }

  public void allow(Allowance a) {
    if (a.dailyLimit() < 1 || a.dailyLimit() > 1000000000)
      throw new IllegalArgumentException("每日额度须为 1 至 10 亿 Token");
    db.transaction(
        c -> {
          try (var q =
              c.prepareStatement(
                  "insert into model_allowances(person_id,route_id,daily_limit,enabled)"
                      + " values(?,?,?,?) on conflict(person_id,route_id) do update set"
                      + " daily_limit=excluded.daily_limit,enabled=excluded.enabled")) {
            q.setString(1, a.personId());
            q.setString(2, a.routeId());
            q.setLong(3, a.dailyLimit());
            q.setBoolean(4, a.enabled());
            q.executeUpdate();
          }
          return null;
        });
  }

  public UUID reserveMeeting(String person, ModelRoute route, long tokens,
      mailuo.workbench.ai.modelgateway.api.MeetingInference.Operation operation) {
    return SqlMeetingBudget.reserve(db, person, route, operation, tokens);
  }

  public UUID reserve(String person, ModelRoute route, long tokens, boolean admin) {
    return reserve(person,route,tokens,admin,PersonalWork.GENERAL_CHAT);
  }
  @Override public UUID reserve(String person, ModelRoute route, long tokens, boolean admin, PersonalWork work) {
    return db.transaction(c -> reservePersonal(c,person,route,tokens,admin,work));
  }
  static UUID reservePersonal(java.sql.Connection c,String person, ModelRoute route, long tokens,
      boolean admin, PersonalWork work) throws java.sql.SQLException {
    try (var lock =
        c.prepareStatement("select pg_advisory_xact_lock(hashtextextended(?,0))")) {
      lock.setString(1, person + "|" + route.id());
      lock.execute();
    }
    if (!admin) {
      long limit;
      try (var q =
          c.prepareStatement(
              "select daily_limit from model_allowances where person_id=? and route_id=? and"
                  + " enabled")) {
        q.setString(1, person);
        q.setString(2, route.id());
        try (var rs = q.executeQuery()) {
          if (!rs.next())
            throw new mailuo.workbench.platform.identity.api.AccessDenied();
          limit = rs.getLong(1);
        }
      }
      try (var q =
          c.prepareStatement(
              "select coalesce(sum(case when reported then input_tokens+output_tokens else"
                  + " reserved_tokens end),0) from model_calls where meeting_operation is null and person_id=? and"
                  + " route_id=? and occurred_at >= date_trunc('day', now() at time zone"
                  + " 'Asia/Shanghai') at time zone 'Asia/Shanghai'")) {
        q.setString(1, person);
        q.setString(2, route.id());
        try (var rs = q.executeQuery()) {
          rs.next();
          if (rs.getLong(1) + tokens > limit)
            throw new ModelExecution.Blocked(ModelExecution.Block.DAILY_QUOTA,"当日模型额度不足（包含在途及待核实调用）");
        }
      }
    }
    UUID id = UUID.randomUUID();
    try (var q =
        c.prepareStatement(
            "insert into model_calls(id,person_id,route_id,state,reserved_tokens,currency,work_type)"
                + " values(?,?,?,'STARTED',?,?,?)")) {
      q.setObject(1, id);
      q.setString(2, person);
      q.setString(3, route.id());
      q.setLong(4, tokens);
      q.setString(5, route.currency());
      q.setString(6, work.name());
      q.executeUpdate();
    }
    return id;
  }

  @Override public List<Row> companyUsage(Range range) {
    return db.transaction(c -> SqlCompanyUsage.read(c,range));
  }
  @Override public Reservation reserveDirect(String person,String scope,DirectRequest request,ModelRoute route,
      long tokens,boolean admin,boolean priced) {
    return db.transaction(c -> SqlDesktopCalls.reserve(c,person,scope,request,route,tokens,admin,priced));
  }
  @Override public Optional<Reservation> priorDirect(String person,String scope,DirectRequest request) {
    return db.transaction(c -> SqlDesktopCalls.prior(c,person,scope,request));
  }
  @Override public void receipt(String person,String scope,UUID id,Receipt receipt) {
    db.transaction(c -> { SqlDesktopCalls.finish(c,person,scope,id,receipt); return null; });
  }

  public void finish(
      UUID id,
      long input,
      long output,
      boolean reported,
      String state,
      String error,
      ModelRoute route) {
    finish(id, input, output, reported, state, error, route, true);
  }

  @Override
  public void finish(UUID id, long input, long output, boolean reported, String state, String error,
                     ModelRoute route, boolean hasPrice) {
    var cost =
        reported && hasPrice
            ? route
                .inputPrice()
                .multiply(BigDecimal.valueOf(input))
                .add(route.outputPrice().multiply(BigDecimal.valueOf(output)))
                .movePointLeft(6)
            : null;
    db.transaction(
        c -> {
          try (var q =
              c.prepareStatement(
                  "update model_calls set"
                      + " state=?,completed_at=now(),input_tokens=?,output_tokens=?,reported=?,cost=?,error_code=?"
                      + " where id=? and state='STARTED'")) {
            q.setString(1, state);
            q.setLong(2, input);
            q.setLong(3, output);
            q.setBoolean(4, reported);
            q.setBigDecimal(5, cost);
            q.setString(6, error);
            q.setObject(7, id);
            q.executeUpdate();
          }
          return null;
        });
  }

  public List<Map<String, Object>> usage(String person, int days) {
    if (days < 1 || days > 366) throw new IllegalArgumentException("统计天数须为 1 至 366");
    return db.transaction(
        c -> {
          var rows = new ArrayList<Map<String, Object>>();
          try (var q =
              c.prepareStatement(
                  "select person_id,route_id,currency,count(*) as calls,coalesce(sum(input_tokens)"
                      + " filter(where reported),0) as input,coalesce(sum(output_tokens)"
                      + " filter(where reported),0) as output,coalesce(sum(cost),0) as"
                      + " cost,count(*) filter(where not reported) as unreported,"
                      + " count(*) filter(where reported and cost is null) as unpriced from model_calls"
                      + " where meeting_operation is null and (?::text is null or person_id=?) and occurred_at>=now()-(? *"
                      + " interval '1 day') group by person_id,route_id,currency order by"
                      + " person_id,route_id")) {
            q.setString(1, person);
            q.setString(2, person);
            q.setInt(3, days);
            try (var rs = q.executeQuery()) {
              while (rs.next())
                rows.add(
                    Map.of(
                        "personId",
                        rs.getString("person_id"),
                        "routeId",
                        rs.getString("route_id"),
                        "currency",
                        rs.getString("currency"),
                        "calls",
                        rs.getLong("calls"),
                        "inputTokens",
                        rs.getLong("input"),
                        "outputTokens",
                        rs.getLong("output"),
                        "configuredCost",
                        rs.getBigDecimal("cost"),
                        "unpricedCalls",
                        rs.getLong("unpriced"),
                        "unreportedCalls",
                        rs.getLong("unreported")));
            }
          }
          return rows;
        });
  }
}
