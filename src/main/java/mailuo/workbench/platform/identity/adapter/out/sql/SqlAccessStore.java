package mailuo.workbench.platform.identity.adapter.out.sql;

import mailuo.workbench.platform.identity.api.AccessGrant;
import mailuo.workbench.platform.identity.api.AccessRole;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.*;
import mailuo.workbench.platform.identity.domain.*;
import mailuo.workbench.platform.identity.port.out.AccessStore;
import mailuo.workbench.platform.persistence.api.RelationalDatabase;

public final class SqlAccessStore implements AccessStore {
  private final RelationalDatabase db;

  public SqlAccessStore(RelationalDatabase db) {
    this.db = db;
  }

  public List<AccessRole> roles() {
    return db.transaction(
        c -> {
          var roles = new ArrayList<AccessRole>();
          try (var q = c.prepareStatement("select * from auth_roles order by name,id");
              var rs = q.executeQuery()) {
            while (rs.next())
              roles.add(
                  new AccessRole(
                      rs.getString("id"),
                      rs.getString("name"),
                      new HashSet<>(
                          Arrays.asList((String[]) rs.getArray("permissions").getArray())),
                      rs.getBoolean("enabled"),
                      rs.getLong("version")));
          }
          return roles;
        });
  }

  public List<AccessGrant> grants(String personId) {
    return db.transaction(
        c -> {
          var grants = new ArrayList<AccessGrant>();
          try (var q =
              c.prepareStatement(
                  "select * from auth_grants where person_id=? order by created_at,id")) {
            q.setString(1, personId);
            try (var rs = q.executeQuery()) {
              while (rs.next()) {
                var end = rs.getTimestamp("effective_until");
                grants.add(
                    new AccessGrant(
                        rs.getObject("id", UUID.class),
                        personId,
                        rs.getString("role_id"),
                        AccessGrant.Scope.valueOf(rs.getString("scope")),
                        new HashSet<>(
                            Arrays.asList((String[]) rs.getArray("organization_ids").getArray())),
                        rs.getString("created_by"),
                        end == null ? null : end.toInstant()));
              }
            }
          }
          return grants;
        });
  }

  public void saveRole(AccessRole role) {
    db.transaction(
        c -> {
          String sql =
              role.version() == 0
                  ? "insert into auth_roles(name,permissions,enabled,version,id) values(?,?,?,1,?)"
                  : "update auth_roles set name=?,permissions=?,enabled=?,version=version+1 where"
                      + " id=? and version=?";
          try (var q = c.prepareStatement(sql)) {
            q.setString(1, role.name());
            q.setArray(2, c.createArrayOf("text", role.permissions().toArray()));
            q.setBoolean(3, role.enabled());
            q.setString(4, role.id());
            if (role.version() > 0) q.setLong(5, role.version());
            if (q.executeUpdate() != 1) throw new IllegalStateException("角色已变更，请重新读取");
          }
          return null;
        });
  }

  public UUID grant(AccessGrant g, UUID requestId) {
    return db.transaction(c -> {
      // 管理员写入频率低。一次短事务串行化“找当前记录、创建、记回执”和撤回，普通权限查询仍可并发。
      try (var lock = c.createStatement()) { lock.execute("lock table auth_grants in share row exclusive mode"); }
      var parameters = new ArrayList<>(List.of(g.personId(), g.roleId(), g.scope().name(),
          g.effectiveUntil() == null ? "" : g.effectiveUntil().toString()));
      parameters.addAll(g.organizationIds().stream().sorted().toList());
      if (requestId != null) {
        var replay = replayGrant(c, g.createdBy(), requestId, parameters);
        if (replay != null) return replay;
      }
      UUID id = equivalentGrant(c, g);
      if (id == null) {
        try (var insert = c.prepareStatement("""
            insert into auth_grants(id,person_id,role_id,scope,organization_ids,created_by,effective_until)
            values(?,?,?,?,?,?,?)
            """)) {
          id = g.id();
          insert.setObject(1, id);
          insert.setString(2, g.personId());
          insert.setString(3, g.roleId());
          insert.setString(4, g.scope().name());
          insert.setArray(5, c.createArrayOf("text", g.organizationIds().toArray()));
          insert.setString(6, g.createdBy());
          insert.setTimestamp(7, g.effectiveUntil() == null ? null : Timestamp.from(g.effectiveUntil()));
          insert.executeUpdate();
        }
      }
      if (requestId != null) {
        try (var save = c.prepareStatement("""
            insert into auth_grant_requests(created_by,request_id,grant_id,parameters) values(?,?,?,?)
            """)) {
          save.setString(1, g.createdBy());
          save.setObject(2, requestId);
          save.setObject(3, id);
          save.setArray(4, c.createArrayOf("text", parameters.toArray()));
          save.executeUpdate();
        }
      }
      return id;
    });
  }

  private UUID equivalentGrant(Connection c, AccessGrant grant) throws SQLException {
    try (var q = c.prepareStatement("""
        select id from auth_grants where person_id=? and role_id=? and scope=?
        and organization_ids @> ? and organization_ids <@ ? and effective_until is not distinct from ?
        order by created_at,id limit 1
        """)) {
      q.setString(1, grant.personId());
      q.setString(2, grant.roleId());
      q.setString(3, grant.scope().name());
      var orgs = c.createArrayOf("text", grant.organizationIds().toArray());
      q.setArray(4, orgs);
      q.setArray(5, orgs);
      q.setTimestamp(6, grant.effectiveUntil() == null ? null : Timestamp.from(grant.effectiveUntil()));
      try (var rows = q.executeQuery()) { return rows.next() ? rows.getObject(1, UUID.class) : null; }
    }
  }

  private UUID replayGrant(Connection c, String actor, UUID requestId, List<String> parameters) throws SQLException {
    try (var q = c.prepareStatement("""
        select r.parameters, r.revoked_at, g.id from auth_grant_requests r left join auth_grants g on g.id=r.grant_id
        where r.created_by=? and r.request_id=?
        """)) {
      q.setString(1, actor);
      q.setObject(2, requestId);
      try (var row = q.executeQuery()) {
        if (!row.next()) return null;
        if (!parameters.equals(Arrays.asList((String[]) row.getArray("parameters").getArray())))
          throw new IllegalStateException("此请求标识已用于其他授权内容");
        var id = row.getObject("id", UUID.class);
        if (id == null || row.getTimestamp("revoked_at") != null)
          throw new IllegalStateException("原授权已撤回，请重新发起授权");
        return id;
      }
    }
  }

  public void revoke(UUID id) {
    db.transaction(
        c -> {
          try (var q = c.prepareStatement("delete from auth_grants where id=?")) {
            q.setObject(1, id);
            q.executeUpdate();
          }
          try (var q = c.prepareStatement("update auth_grant_requests set revoked_at=now() where grant_id=? and revoked_at is null")) {
            q.setObject(1, id);
            q.executeUpdate();
          }
          return null;
        });
  }
}
