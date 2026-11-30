package mailuo.workbench.platform.persistence.api;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import org.slf4j.LoggerFactory;

/** 单工作站的关系库入口。调用者通过预编译语句传参，每次操作明确提交或回滚。 */
public final class RelationalDatabase implements AutoCloseable {
  @FunctionalInterface
  public interface Operation<T> {
    T run(Connection connection) throws SQLException;
  }

  public static final class Unavailable extends RuntimeException {
    public Unavailable(SQLException cause) {
      super("公司关系数据库暂时不可用", cause);
    }
  }

  private final HikariDataSource pool;

  public RelationalDatabase(String url, String user, String password) {
    this(url,user,password,10);
  }

  public RelationalDatabase(String url, String user, String password, int maxConnections) {
    if (url == null || !url.startsWith("jdbc:postgresql:"))
      throw new IllegalArgumentException("请配置 PostgreSQL JDBC 地址");
    var config = new HikariConfig();
    config.setJdbcUrl(url);
    config.setUsername(user);
    config.setPassword(password);
    config.setMaximumPoolSize(maxConnections);
    config.setMinimumIdle(1);
    config.setConnectionTimeout(5_000);
    config.setValidationTimeout(2_000);
    config.setInitializationFailTimeout(-1);
    config.setAutoCommit(false);
    config.addDataSourceProperty("connectTimeout", "5");
    config.addDataSourceProperty("socketTimeout", "30");
    config.addDataSourceProperty("tcpKeepAlive", "true");
    pool = new HikariDataSource(config);
  }

  public <T> T transaction(Operation<T> operation) {
    try {
      var connection = pool.getConnection();
      boolean ended = false;
      try {
        var result = operation.run(connection);
        connection.commit();
        ended = true;
        return result;
      } catch (SQLException | RuntimeException | Error failure) {
        try {
          connection.rollback();
          ended = true;
        } catch (SQLException rollbackFailure) {
          failure.addSuppressed(rollbackFailure);
        }
        throw failure;
      } finally {
        if (ended) resetSession(connection);
        else pool.evictConnection(connection);
        try {
          connection.close();
        } catch (SQLException releaseFailure) {
          discardFailedConnection(connection, releaseFailure);
        }
      }
    } catch (SQLException failure) {
      if ("23505".equals(failure.getSQLState()))
        throw new IllegalStateException("编号或关联记录已存在", failure);
      throw new Unavailable(failure);
    }
  }

  private void resetSession(Connection connection) {
    // JDBC property resets alone do not release session advisory locks, temporary tables or SQL-level settings.
    try {
      connection.setAutoCommit(true);
      try (var statement = connection.createStatement()) { statement.execute("DISCARD ALL"); }
    } catch (SQLException failure) {
      discardFailedConnection(connection, failure);
    }
  }

  private void discardFailedConnection(Connection connection, SQLException failure) {
    // Once commit or rollback has completed, cleanup errors must not change the caller's outcome.
    pool.evictConnection(connection);
    LoggerFactory.getLogger(RelationalDatabase.class)
        .warn("数据库连接清理失败，已移出连接池。SQLState={}", failure.getSQLState());
  }

  @Override public void close() { pool.close(); }

  public void migrate() {
    try (var input = getClass().getResourceAsStream("/db/infrastructure-v1.sql")) {
      if (input == null) throw new IllegalStateException("缺少基础设施数据库脚本");
      String script = new String(input.readAllBytes(), StandardCharsets.UTF_8);
      transaction(
          connection -> {
            try (var lock = connection.createStatement()) {
              lock.execute("select pg_advisory_xact_lock(722184922)");
              // PostgreSQL JDBC also handles semicolons inside dollar-quoted migration blocks.
              lock.execute(script);
            }
            return null;
          });
    } catch (IOException failure) {
      throw new IllegalStateException("无法读取数据库脚本", failure);
    }
  }
}
