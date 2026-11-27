package mailuo.workbench.platform.persistence.api;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.util.*;

/** 单工作站的关系库入口。调用者通过预编译语句传参，每次操作明确提交或回滚。 */
public final class RelationalDatabase {
  @FunctionalInterface
  public interface Operation<T> {
    T run(Connection connection) throws SQLException;
  }

  public static final class Unavailable extends RuntimeException {
    public Unavailable(SQLException cause) {
      super("公司关系数据库暂时不可用", cause);
    }
  }

  private final String url;
  private final Properties credentials = new Properties();

  public RelationalDatabase(String url, String user, String password) {
    if (url == null || !url.startsWith("jdbc:postgresql:"))
      throw new IllegalArgumentException("请配置 PostgreSQL JDBC 地址");
    this.url = url;
    credentials.setProperty("user", user);
    credentials.setProperty("password", password);
    credentials.setProperty("connectTimeout", "5");
    credentials.setProperty("socketTimeout", "30");
  }

  public <T> T transaction(Operation<T> operation) {
    try (var connection = DriverManager.getConnection(url, credentials)) {
      connection.setAutoCommit(false);
      try {
        var result = operation.run(connection);
        connection.commit();
        return result;
      } catch (SQLException | RuntimeException failure) {
        connection.rollback();
        throw failure;
      }
    } catch (SQLException failure) {
      if ("23505".equals(failure.getSQLState()))
        throw new IllegalStateException("编号或关联记录已存在", failure);
      throw new Unavailable(failure);
    }
  }

  public void migrate() {
    try (var input = getClass().getResourceAsStream("/db/infrastructure-v1.sql")) {
      if (input == null) throw new IllegalStateException("缺少基础设施数据库脚本");
      String script = new String(input.readAllBytes(), StandardCharsets.UTF_8);
      transaction(
          connection -> {
            try (var lock = connection.createStatement()) {
              lock.execute("select pg_advisory_xact_lock(722184922)");
              for (String statement : script.split(";"))
                if (!statement.isBlank()) lock.execute(statement);
            }
            return null;
          });
    } catch (IOException failure) {
      throw new IllegalStateException("无法读取数据库脚本", failure);
    }
  }
}
