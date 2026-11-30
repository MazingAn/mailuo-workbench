package mailuo.workbench.ai.transcription.adapter.out;

import java.util.List;
import java.util.Map;
import mailuo.workbench.ai.transcription.api.SpeechProcessing;
import tools.jackson.databind.json.JsonMapper;

/** 识别与合成各自常驻，避免官方依赖版本互相覆盖，也避免朗读阻塞语音输入。 */
public final class LocalSpeechEngines implements SpeechProcessing, AutoCloseable {
  private final LocalSpeechProcess recognition;
  private final LocalSpeechProcess synthesis;
  private final boolean sameMachineClient;
  private final java.util.function.Supplier<mailuo.workbench.ai.transcription.api.SpeechVoice> voices;
  private final SpeechEngineRecovery recovery;
  private final java.util.concurrent.ExecutorService startup = java.util.concurrent.Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("speech-warmup-",0).factory());
  public LocalSpeechEngines(List<String> recognition, List<String> synthesis, JsonMapper json) {
    this(recognition,synthesis,json,false);
  }
  public LocalSpeechEngines(List<String> recognition,List<String> synthesis,JsonMapper json,boolean sameMachineClient){
    this(recognition,synthesis,json,sameMachineClient,()->null);
  }
  public LocalSpeechEngines(List<String> recognition,List<String> synthesis,JsonMapper json,boolean sameMachineClient,java.util.function.Supplier<mailuo.workbench.ai.transcription.api.SpeechVoice> voices){
    this(recognition,synthesis,json,sameMachineClient,voices,null,java.time.Duration.ofSeconds(5),java.time.Duration.ofSeconds(5));
  }
  public LocalSpeechEngines(List<String> recognition,List<String> synthesis,JsonMapper json,boolean sameMachineClient,java.util.function.Supplier<mailuo.workbench.ai.transcription.api.SpeechVoice> voices,java.nio.file.Path diagnostics){
    this(recognition,synthesis,json,sameMachineClient,voices,diagnostics,java.time.Duration.ofSeconds(5),java.time.Duration.ofSeconds(5));
  }
  LocalSpeechEngines(List<String> recognition,List<String> synthesis,JsonMapper json,boolean sameMachineClient,java.util.function.Supplier<mailuo.workbench.ai.transcription.api.SpeechVoice> voices,java.nio.file.Path diagnostics,java.time.Duration poll,java.time.Duration retry){
    this.voices=voices;
    this.sameMachineClient=sameMachineClient;
    this.recognition = new LocalSpeechProcess(recognition, json,"recognition",diagnostics);
    this.synthesis = new LocalSpeechProcess(synthesis, json,"synthesis",diagnostics);
    recovery=new SpeechEngineRecovery(this.synthesis,()->selected(new Request("warmup-tts",null,null)),poll,retry);
  }
  @Override public Map<String,Object> process(Request request) {
    if(request.operation().startsWith("synthesize-"))throw new IllegalArgumentException("连续朗读必须逐帧接收");
    if(request.operation().equals("status")){var status=new java.util.LinkedHashMap<>(synthesis.status());status.putAll(recovery.status());return Map.of("recognition",recognition.status(),"synthesis",status,"sameMachineClient",sameMachineClient);}
    if(request.operation().equals("cancel"))return Map.of("cancelled",synthesis.cancel(request.text())|recognition.cancel(request.text()));
    if(request.operation().equals("warmup-tts")){recovery.awaitReady();return synthesis.status();}
    if(request.operation().equals("synthesize"))recovery.awaitReady();
    return (java.util.Set.of("synthesize","warmup-tts","append-speech","finish-speech").contains(request.operation()) ? synthesis : recognition).process(selected(request));
  }
  public void warmupAsync() {
    recognition.markWarming();
    startup.submit(()->warm(recognition,"warmup"));recovery.start();
  }
  @Override public Map<String,Object> transcribeMeeting(Request recording, java.util.UUID scope, java.util.UUID chunkId) {
    return recognition.transcribeMeeting(recording, scope, chunkId);
  }
  private Request selected(Request request) {
    if (!request.operation().startsWith("synthesize") && !request.operation().equals("warmup-tts")) return request;
    return new Request(request.operation(),request.audio(),request.text(),request.requestId(),request.context(),voices.get());
  }
  @Override public Map<String,Object> stream(Request request,java.util.function.Consumer<Map<String,Object>> frames){recovery.awaitReady();return synthesis.stream(selected(request),frames);}
  @Override public Map<String,Object> preview(Request request,mailuo.workbench.ai.transcription.api.SpeechVoice voice,java.util.function.Consumer<Map<String,Object>> frames){
    recovery.awaitReady();return synthesis.stream(new Request(request.operation(),null,request.text(),request.requestId(),null,voice),frames);
  }
  private static void warm(LocalSpeechProcess engine,String operation) {
    if(!Boolean.TRUE.equals(engine.status().get("configured")))return;
    try{engine.process(new Request(operation,null,null));}
    catch(RuntimeException failure){System.getLogger(LocalSpeechEngines.class.getName()).log(System.Logger.Level.WARNING,"语音启动预热失败："+operation,failure);}
  }
  @Override public void close() { recovery.close();recognition.close();synthesis.close();startup.shutdownNow(); }
}
