package mailuo.workbench.platform.persistence;

import static org.junit.jupiter.api.Assertions.*;

import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.*;
import mailuo.workbench.platform.persistence.api.RelationalDatabase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named="MAILUO_SQL_URL",matches=".+")
class RelationalDatabasePoolTests {
  final String url = System.getenv("MAILUO_SQL_URL"), user = System.getenv("MAILUO_SQL_USERNAME"), password = System.getenv("MAILUO_SQL_PASSWORD");

  static int number(Connection connection,String query) throws SQLException {
    try (var statement=connection.createStatement();var rows=statement.executeQuery(query)) {
      assertTrue(rows.next());
      return rows.getInt(1);
    }
  }

  @Test void hundredsOfTransactionsShareBoundedPhysicalSessionsAndCloseWithTheirOwner() throws Exception {
    var pids = ConcurrentHashMap.<Integer>newKeySet();
    var pool = new RelationalDatabase(url,user,password,3);
    long started = System.nanoTime();
    try (pool; var workers=Executors.newVirtualThreadPerTaskExecutor()) {
      var ready = new CountDownLatch(1);
      var tasks=new ArrayList<Callable<Void>>();
      for (int i=0;i<24;i++) tasks.add(() -> {
        ready.await();
        for(int n=0;n<20;n++)
          pids.add(pool.transaction(c -> number(c,"select pg_backend_pid(), pg_sleep(0.002)")));
        return null;
      });
      var work = tasks.stream().map(workers::submit).toList();
      ready.countDown();
      for(var future:work) future.get(30,TimeUnit.SECONDS);
      assertEquals(3,pids.size());
    }
    System.out.printf("pool qa: 480 transactions, 24 callers, %d backend sessions, %d ms%n",pids.size(),(System.nanoTime()-started)/1_000_000);
    try(var control=DriverManager.getConnection(url,user,password)) {
      for(int id:pids) assertEquals(0,number(control,"select count(*) from pg_stat_activity where pid="+id+" and datname=current_database()"));
    }
    assertThrows(RelationalDatabase.Unavailable.class,() -> pool.transaction(c -> number(c,"select 1")));
  }

  @Test void rollbackAndCleanupPreserveTheDatabasesOriginalSearchPathAndIsolation() throws Exception {
    String schema = "qa_pool_"+UUID.randomUUID().toString().replace("-","");
    try(var control=DriverManager.getConnection(url,user,password);var ddl=control.createStatement()) {
      ddl.execute("create schema "+schema);
      try(var db=new RelationalDatabase(url+(url.contains("?")?"&":"?")+"currentSchema="+schema,user,password,1)) {
        int initial=db.transaction(c -> {
          try(var s=c.createStatement()){s.execute("create table entry(id integer primary key)");}
          return number(c,"select pg_backend_pid()");
        });
        assertThrows(IllegalArgumentException.class,() -> db.transaction(c -> {
          try(var s=c.createStatement()){s.executeUpdate("insert into entry values(1)");}
          throw new IllegalArgumentException("取消事务");
        }));
        db.transaction(c -> {
          c.setTransactionIsolation(Connection.TRANSACTION_SERIALIZABLE);
          try(var s=c.createStatement()){
            s.executeUpdate("insert into entry values(1)");
            s.execute("create temporary table private_temp(id integer)");
            s.execute("select pg_advisory_lock(1741993)");
            s.execute("set application_name = 'qa_changed_session'");
          }
          c.setSchema("pg_catalog");
          return null;
        });
        assertThrows(IllegalStateException.class,() -> db.transaction(c -> {
          try(var s=c.createStatement()){s.executeUpdate("insert into entry values(2),(1)");}
          return null;
        }));
        db.transaction(c -> {
          assertFalse(c.getAutoCommit());
          assertEquals(Connection.TRANSACTION_READ_COMMITTED,c.getTransactionIsolation());
          assertEquals(schema,c.getSchema());
          assertEquals(1,number(c,"select count(*) from entry"));
          assertEquals(0,number(c,"select count(*) from pg_locks where locktype='advisory' and pid=pg_backend_pid()"));
          assertEquals(1,number(c,"select (to_regclass('pg_temp.private_temp') is null and current_setting('application_name') <> 'qa_changed_session')::int"));
          return null;
        });
        db.transaction(c -> {c.setReadOnly(true);return number(c,"select 1");});
        db.transaction(c -> {assertFalse(c.isReadOnly());assertEquals(initial,number(c,"select pg_backend_pid()"));return null;});
      } finally {ddl.execute("drop schema "+schema+" cascade");}
    }
  }

  @Test void aFailedTransactionIsNeverReplayedAndTheNextTransactionUsesANewBackend() throws Exception {
    var attempts=new AtomicInteger();
    try(var pool=new RelationalDatabase(url,user,password,1);var control=DriverManager.getConnection(url,user,password)) {
      int before=pool.transaction(c -> number(c,"select pg_backend_pid()"));
      assertThrows(RelationalDatabase.Unavailable.class,() -> pool.transaction(c -> {
        attempts.incrementAndGet();
        assertEquals(before,number(c,"select pg_backend_pid()"));
        assertEquals(1,number(control,"select pg_terminate_backend(pid)::int from pg_stat_activity where pid="+before+" and datname=current_database()"));
        return number(c,"select 1");
      }));
      int after=pool.transaction(c -> number(c,"select pg_backend_pid()"));
      assertNotEquals(before,after);
      assertEquals(1,attempts.get());
      assertEquals(after,(int)pool.transaction(c -> number(c,"select pg_backend_pid()")));
    }
  }

  @Test void losingTheConnectionDuringHikariCloseDoesNotReportACommittedWriteAsFailed() throws Exception {
    String table="qa_release_"+UUID.randomUUID().toString().replace("-","");
    var killed=new AtomicBoolean();
    var pid=new AtomicInteger();
    var logger=Logger.getLogger("org.postgresql.core.v3.QueryExecutorImpl");
    var priorLevel=logger.getLevel();
    boolean priorParents=logger.getUseParentHandlers();
    try(var control=DriverManager.getConnection(url,user,password);var ddl=control.createStatement();
        var pool=new RelationalDatabase(url+(url.contains("?")?"&":"?")+"preferQueryMode=simple",user,password,1)) {
      ddl.execute("create table "+table+"(id integer primary key)");
      // Hikari restores the JDBC isolation setting inside proxy.close(), after COMMIT and DISCARD ALL.
      var fault=new Handler() {
        @Override public void publish(LogRecord event) {
          var args=event.getParameters();
          if (pid.get()==0 || !event.getMessage().contains("SimpleQuery") || args==null || args.length!=1
              || !args[0].toString().toUpperCase(Locale.ROOT).contains("ISOLATION LEVEL READ COMMITTED")
              || !killed.compareAndSet(false,true)) return;
          try {
            assertEquals(1,number(control,"select count(*) from "+table));
            assertEquals(1,number(control,"select pg_terminate_backend("+pid.get()+",2000)::int"));
          } catch(SQLException error) {throw new AssertionError(error);}
        }
        @Override public void flush() {}
        @Override public void close() {}
      };
      try {
        logger.setUseParentHandlers(false);
        logger.setLevel(Level.FINEST);
        logger.addHandler(fault);
        int result=pool.transaction(c -> {
          c.setTransactionIsolation(Connection.TRANSACTION_SERIALIZABLE);
          pid.set(number(c,"select pg_backend_pid()"));
          try(var insert=c.createStatement()) {return insert.executeUpdate("insert into "+table+" values(1)");}
        });
        assertEquals(1,result);
        assertTrue(killed.get());
        assertEquals(1,number(control,"select count(*) from "+table));
        assertNotEquals(pid.get(),(int)pool.transaction(c -> number(c,"select pg_backend_pid()")));
      } finally {
        logger.removeHandler(fault);
        logger.setLevel(priorLevel);
        logger.setUseParentHandlers(priorParents);
        ddl.execute("drop table "+table);
      }
    }
  }
}
