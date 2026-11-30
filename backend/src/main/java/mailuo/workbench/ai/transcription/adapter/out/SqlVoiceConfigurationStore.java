package mailuo.workbench.ai.transcription.adapter.out;

import java.time.Instant;
import java.sql.Timestamp;
import mailuo.workbench.ai.transcription.domain.VoiceConfiguration;
import mailuo.workbench.ai.transcription.port.out.VoiceConfigurationStore;
import mailuo.workbench.platform.persistence.api.RelationalDatabase;

/** 公司只有一条生效声线，版本用于并发修改及客户端旧音频失效。 */
public final class SqlVoiceConfigurationStore implements VoiceConfigurationStore {
  private final RelationalDatabase db;
  public SqlVoiceConfigurationStore(RelationalDatabase db) { this.db = db; }
  public void initialize() {
    db.transaction(connection -> {
      try (var sql = connection.createStatement()) {
        sql.execute("select pg_advisory_xact_lock(722184924)");
        sql.execute("create table if not exists speech_voice_configuration (singleton boolean primary key check(singleton), speaker varchar(32) not null, version bigint not null check(version>0), updated_by varchar(128), updated_at timestamptz)");
        sql.execute("insert into speech_voice_configuration(singleton,speaker,version) values(true,'vivian',1) on conflict do nothing");
      }
      return null;
    });
  }
  @Override public VoiceConfiguration read() {
    return db.transaction(connection -> {
      try (var query = connection.prepareStatement("select speaker,version from speech_voice_configuration where singleton=true"); var rows = query.executeQuery()) {
        if (!rows.next()) throw new IllegalStateException("公司语音配置尚未初始化");
        return new VoiceConfiguration(rows.getString(1), rows.getLong(2));
      }
    });
  }
  @Override public VoiceConfiguration save(String speaker, long expectedVersion, String actor, Instant at) {
    new VoiceConfiguration(speaker, expectedVersion);
    return db.transaction(connection -> {
      try (var update = connection.prepareStatement("update speech_voice_configuration set speaker=?,version=version+1,updated_by=?,updated_at=? where singleton=true and version=? returning speaker,version")) {
        update.setString(1, speaker); update.setString(2, actor); update.setTimestamp(3, Timestamp.from(at)); update.setLong(4, expectedVersion);
        try (var rows = update.executeQuery()) {
          if (!rows.next()) throw new IllegalStateException("音色配置已被其他管理员修改，请刷新后重试");
          return new VoiceConfiguration(rows.getString(1), rows.getLong(2));
        }
      }
    });
  }
}
