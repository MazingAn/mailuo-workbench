package mailuo.workbench.platform.identity.adapter.out.sql;

import mailuo.workbench.platform.identity.api.AccessGrant;
import mailuo.workbench.platform.identity.api.AccessRole;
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

  public void grant(AccessGrant g) {
    db.transaction(
        c -> {
          try (var q =
              c.prepareStatement(
                  "insert into"
                      + " auth_grants(id,person_id,role_id,scope,organization_ids,created_by,effective_until)"
                      + " values(?,?,?,?,?,?,?)")) {
            q.setObject(1, g.id());
            q.setString(2, g.personId());
            q.setString(3, g.roleId());
            q.setString(4, g.scope().name());
            q.setArray(5, c.createArrayOf("text", g.organizationIds().toArray()));
            q.setString(6, g.createdBy());
            q.setTimestamp(
                7, g.effectiveUntil() == null ? null : Timestamp.from(g.effectiveUntil()));
            q.executeUpdate();
          }
          return null;
        });
  }

  public void revoke(UUID id) {
    db.transaction(
        c -> {
          try (var q = c.prepareStatement("delete from auth_grants where id=?")) {
            q.setObject(1, id);
            q.executeUpdate();
          }
          return null;
        });
  }
}
