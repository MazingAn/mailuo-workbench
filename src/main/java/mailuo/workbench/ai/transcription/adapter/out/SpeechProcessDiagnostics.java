package mailuo.workbench.ai.transcription.adapter.out;

import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.logging.*;

/** 只记录技术状态，不记录录音、朗读正文或认证信息。文件滚动保留，便于追查退出原因。 */
final class SpeechProcessDiagnostics implements AutoCloseable {
  private final String engine;
  private final Logger file = Logger.getAnonymousLogger();
  private FileHandler handler;
  private volatile Map<String,Object> lastFailure = Map.of();
  SpeechProcessDiagnostics(String engine, Path directory) {
    this.engine=engine; file.setUseParentHandlers(false);
    if(directory!=null)try {
      java.nio.file.Files.createDirectories(directory);
      handler=new FileHandler(directory.resolve(engine+"-%g.log").toString(),2_000_000,3,true);
      handler.setFormatter(new SimpleFormatter());file.addHandler(handler);
    } catch(java.io.IOException failure) { System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING,"无法打开语音诊断文件",failure); }
  }
  synchronized void event(String reason,long pid,String operation,String task,Throwable failure) {
    String id=UUID.randomUUID().toString();
    if(failure!=null||reason.equals("unexpected_exit")||reason.equals("cancel_timeout"))
      lastFailure=Map.of("id",id,"reason",reason,"at",Instant.now().toString());
    String message="speech engine="+engine+" reason="+reason+" pid="+pid+" operation="+operation+" task="+task+" diagnosticId="+id;
    if(handler!=null){file.log(failure==null?Level.INFO:Level.WARNING,message,failure);handler.flush();}
    if(failure!=null||reason.equals("unexpected_exit")||reason.equals("cancel_timeout"))
      System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING,message,failure);
  }
  Map<String,Object> lastFailure(){return lastFailure;}
  @Override public synchronized void close(){if(handler!=null){handler.close();handler=null;}}
}
