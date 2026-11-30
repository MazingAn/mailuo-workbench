package mailuo.workbench.bootstrap.http;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.UUID;
import java.nio.charset.StandardCharsets;
import mailuo.workbench.ai.transcription.api.SpeechProcessing;
import mailuo.workbench.ai.transcription.application.SpeechVoices;
import mailuo.workbench.platform.identity.api.Identity;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter;
import tools.jackson.databind.json.JsonMapper;

/** 一个回复一个任务，PCM逐帧传输；不在HTTP层重建音色或切成独立短句。 */
@RestController
public final class SpeechStreamController {
  private final Identity identity;
  private final SpeechProcessing speech;
  private final JsonMapper json;
  private final SpeechVoices voices;
  public SpeechStreamController(Identity identity,SpeechProcessing speech,JsonMapper json,SpeechVoices voices){this.identity=identity;this.speech=speech;this.json=json;this.voices=voices;}
  @PostMapping(value="/api/v1/speech/stream",produces="application/x-ndjson")
  public ResponseEntity<ResponseBodyEmitter> stream(HttpServletRequest request,@RequestBody SpeechProcessing.Request input){
    if(!java.util.Set.of("synthesize-stream","synthesize-live").contains(input.operation()))throw new IllegalArgumentException("连续朗读操作无效");
    var token=BearerSessionToken.from(request.getHeader("Authorization"));
    var owner=identity.currentActor(token).employeeId();
    var id=UUID.nameUUIDFromBytes((owner+"\0"+input.requestId()).getBytes(StandardCharsets.UTF_8)).toString();
    var scoped=new SpeechProcessing.Request(input.operation(),null,input.text(),id,null);
    return response(id,()->checkOwner(token,owner,false),frames->speech.stream(scoped,frames));
  }
  public record PreviewInput(String speaker,String requestId){}
  public record PreviewCancel(String requestId){}
  @PostMapping(value="/api/v1/admin/speech/preview",produces="application/x-ndjson")
  public ResponseEntity<ResponseBodyEmitter> preview(HttpServletRequest request,@RequestBody PreviewInput input){
    var token=BearerSessionToken.from(request.getHeader("Authorization"));
    var actor=identity.currentActor(token);
    var voice=voices.preview(actor,input.speaker());
    var original=new SpeechProcessing.Request("synthesize-stream",null,SpeechVoices.PREVIEW_TEXT,input.requestId());
    var id=previewId(actor.employeeId(),original.requestId());
    var scoped=new SpeechProcessing.Request(original.operation(),null,original.text(),id,null);
    return response(id,()->checkOwner(token,actor.employeeId(),true),frames->speech.preview(scoped,voice,frames));
  }
  @PostMapping("/api/v1/admin/speech/preview/cancel")
  public Map<String,Object> cancelPreview(HttpServletRequest request,@RequestBody PreviewCancel input){
    var actor=identity.currentActor(BearerSessionToken.from(request.getHeader("Authorization")));
    voices.requirePreview(actor);
    new SpeechProcessing.Request("cancel",null,input.requestId());
    return speech.process(new SpeechProcessing.Request("cancel",null,previewId(actor.employeeId(),input.requestId())));
  }
  private String previewId(String owner,String requestId){return UUID.nameUUIDFromBytes(("preview\0"+owner+"\0"+requestId).getBytes(StandardCharsets.UTF_8)).toString();}
  private void checkOwner(String token,String owner,boolean preview){
    var actor=identity.currentActor(token);
    if(!owner.equals(actor.employeeId()))throw new mailuo.workbench.platform.identity.api.InvalidSessionException();
    if(preview)voices.requirePreview(actor);
  }
  @FunctionalInterface private interface AudioTask {Map<String,Object> run(java.util.function.Consumer<Map<String,Object>> frames);}
  private ResponseEntity<ResponseBodyEmitter> response(String id,Runnable authorize,AudioTask task){
    var emitter=new ResponseBodyEmitter(1_205_000L);
    var completed=new java.util.concurrent.atomic.AtomicBoolean();
    Runnable cancel=()->{if(!completed.get())Thread.startVirtualThread(()->speech.process(new SpeechProcessing.Request("cancel",null,id)));};
    emitter.onTimeout(cancel);emitter.onError(ignored->cancel.run());
    Thread.startVirtualThread(()->{
      try{
        authorize.run();
        var last=task.run(frame->{
          authorize.run();
          send(emitter,frame);
        });
        authorize.run();
        var completion=new java.util.HashMap<>(last);completion.put("done",true);send(emitter,completion);
      }catch(RuntimeException failure){
        var diagnosticId=UUID.randomUUID().toString();
        System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING,"语音流失败 task="+id+" diagnosticId="+diagnosticId,failure);
        try{send(emitter,Map.of("done",true,"error","连续朗读中断，请重试；已接收的音频仍可重听","diagnosticId",diagnosticId));}catch(RuntimeException ignored){}
      }finally{completed.set(true);emitter.complete();}
    });
    return ResponseEntity.ok().header("Cache-Control","no-store").header("X-Accel-Buffering","no").contentType(MediaType.parseMediaType("application/x-ndjson")).body(emitter);
  }
  private void send(ResponseBodyEmitter emitter,Map<String,Object> frame){
    try{emitter.send(json.writeValueAsString(frame)+"\n",MediaType.parseMediaType("application/x-ndjson"));}
    catch(java.io.IOException failure){throw new SpeechProcessing.Unavailable("朗读连接中断",failure);}
  }
}
