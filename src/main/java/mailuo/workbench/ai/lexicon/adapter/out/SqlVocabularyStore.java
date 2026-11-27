package mailuo.workbench.ai.lexicon.adapter.out;

import java.util.*;
import java.time.Instant;
import java.sql.Timestamp;
import mailuo.workbench.ai.lexicon.api.Vocabulary.Entry;
import mailuo.workbench.ai.lexicon.api.Vocabulary.Term;
import mailuo.workbench.ai.lexicon.port.out.VocabularyStore;
import mailuo.workbench.platform.persistence.api.RelationalDatabase;
import tools.jackson.databind.json.JsonMapper;

public final class SqlVocabularyStore implements VocabularyStore {
  private final RelationalDatabase db;
  private final JsonMapper json;
  public SqlVocabularyStore(RelationalDatabase db, JsonMapper json){this.db=db;this.json=json;}
  public void initialize() {
    try(var input=getClass().getResourceAsStream("/db/speech-lexicon-v1.sql")){
      if(input==null)throw new IllegalStateException("缺少词库数据库脚本");
      var script=new String(input.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
      db.transaction(c->{try(var statement=c.createStatement()){statement.execute("select pg_advisory_xact_lock(722184923)");for(var sql:script.split(";"))if(!sql.isBlank())statement.execute(sql);}return null;});
    }catch(java.io.IOException e){throw new IllegalStateException("无法读取词库数据库脚本",e);}
  }
  @Override public Optional<Snapshot> snapshot(String cursor,String owner,Instant now){return db.transaction(c->{
    try(var q=c.prepareStatement("select authorization_version,expires_at,content from speech_vocabulary_snapshots where cursor=? and owner=? and expires_at>?")){
      q.setString(1,cursor);q.setString(2,owner);q.setTimestamp(3,Timestamp.from(now));try(var r=q.executeQuery()){if(!r.next())return Optional.empty();return Optional.of(new Snapshot(cursor,owner,r.getString(1),r.getTimestamp(2).toInstant(),List.of(json.readValue(r.getString(3),Term[].class))));}
    }});}
  @Override public void remember(Snapshot snapshot){db.transaction(c->{
    try(var q=c.prepareStatement("insert into speech_vocabulary_snapshots(cursor,owner,authorization_version,expires_at,content) values (?,?,?,?,?)")){
      q.setString(1,snapshot.cursor());q.setString(2,snapshot.owner());q.setString(3,snapshot.authorization());q.setTimestamp(4,Timestamp.from(snapshot.expiresAt()));q.setString(5,json.writeValueAsString(snapshot.terms()));q.executeUpdate();}
    try(var q=c.prepareStatement("delete from speech_vocabulary_snapshots where owner=? and cursor not in (select cursor from speech_vocabulary_snapshots where owner=? order by expires_at desc limit 10)")){q.setString(1,snapshot.owner());q.setString(2,snapshot.owner());q.executeUpdate();}return null;});}
  @Override public List<Entry> entries(){return db.transaction(c->{var rows=new ArrayList<Entry>();try(var q=c.prepareStatement("select content from speech_vocabulary_entries order by id");var r=q.executeQuery()){while(r.next())rows.add(json.readValue(r.getString(1),Entry.class));}return rows;});}
  @Override public Optional<Entry> entry(String id){return db.transaction(c->{try(var q=c.prepareStatement("select content from speech_vocabulary_entries where id=?")){q.setString(1,id);try(var r=q.executeQuery()){return r.next()?Optional.of(json.readValue(r.getString(1),Entry.class)):Optional.empty();}}});}
  @Override public boolean save(String id,long expected,Entry entry){return db.transaction(c->{
    String sql=expected==0?"insert into speech_vocabulary_entries(id,version,content) values (?,?,?) on conflict do nothing":"update speech_vocabulary_entries set version=?,content=? where id=? and version=?";
    try(var q=c.prepareStatement(sql)){if(expected==0){q.setString(1,id);q.setLong(2,entry.version());q.setString(3,json.writeValueAsString(entry));}else{q.setLong(1,entry.version());q.setString(2,json.writeValueAsString(entry));q.setString(3,id);q.setLong(4,expected);}return q.executeUpdate()==1;}
  });}
}
