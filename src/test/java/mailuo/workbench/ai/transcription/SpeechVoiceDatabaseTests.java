package mailuo.workbench.ai.transcription;

import static org.junit.jupiter.api.Assertions.*;
import java.sql.DriverManager;
import java.time.Instant;
import java.util.Properties;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import mailuo.workbench.ai.transcription.adapter.out.SqlVoiceConfigurationStore;
import mailuo.workbench.platform.persistence.api.RelationalDatabase;

/** 仅在显式指定时使用开发库连接；所有写入都限制在随机QA schema。 */
@EnabledIfSystemProperty(named="mailuo.speech.voice.database-test",matches="true")
class SpeechVoiceDatabaseTests {
  @Test void configurationPersistsAndConcurrentAdministratorsCannotOverwriteEachOther() throws Exception {
    var properties = new Properties();
    try (var input = java.nio.file.Files.newInputStream(java.nio.file.Path.of("src/main/resources/application.properties"))) { properties.load(input); }
    String url=System.getenv().getOrDefault("MAILUO_SQL_URL",properties.getProperty("mailuo.sql.url"));
    String user=System.getenv().getOrDefault("MAILUO_SQL_USERNAME",properties.getProperty("mailuo.sql.username"));
    String password=System.getenv().getOrDefault("MAILUO_SQL_PASSWORD",properties.getProperty("mailuo.sql.password"));
    String schema="qa_speech_voice_"+UUID.randomUUID().toString().replace("-","");
    assertTrue(schema.matches("qa_speech_voice_[a-f0-9]{32}"));
    try (var connection=DriverManager.getConnection(url,user,password); var sql=connection.createStatement()) {
      sql.execute("create schema "+schema);
      try {
        var db=new RelationalDatabase(url+(url.contains("?")?"&":"?")+"currentSchema="+schema,user,password);
        var store=new SqlVoiceConfigurationStore(db);store.initialize();store.initialize();
        assertEquals("vivian",store.read().speaker());assertEquals(1,store.read().version());
        try(var tasks=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
          var first=tasks.submit(()->{try{store.save("serena",1,"admin-one",Instant.now());return true;}catch(IllegalStateException stale){return false;}});
          var second=tasks.submit(()->{try{store.save("uncle_fu",1,"admin-two",Instant.now());return true;}catch(IllegalStateException stale){return false;}});
          assertNotEquals(first.get(),second.get());
        }
        var reopened=new SqlVoiceConfigurationStore(db);reopened.initialize();
        assertEquals(2,reopened.read().version());assertNotEquals("vivian",reopened.read().speaker());
        assertThrows(IllegalStateException.class,()->reopened.save("vivian",1,"stale",Instant.now()));
        try(var rows=sql.executeQuery("select updated_by from "+schema+".speech_voice_configuration")){assertTrue(rows.next());assertTrue(rows.getString(1).startsWith("admin-"));}
      } finally { sql.execute("drop schema "+schema+" cascade"); }
      try(var rows=sql.executeQuery("select schema_name from information_schema.schemata where schema_name='"+schema+"'")){assertFalse(rows.next());}
    }
  }
}
