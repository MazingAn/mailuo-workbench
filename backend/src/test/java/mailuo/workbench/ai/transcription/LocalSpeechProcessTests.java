package mailuo.workbench.ai.transcription;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Path;
import java.util.List;
import mailuo.workbench.ai.transcription.api.SpeechProcessing.Request;
import mailuo.workbench.ai.transcription.adapter.out.LocalSpeechProcess;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class LocalSpeechProcessTests {
  @Test void liveTextAppendsBypassAudioQueueAndRejectChangedOrUnknownPrefix()throws Exception{
    try(var engine=new LocalSpeechProcess(fixture(),JsonMapper.builder().build());var tasks=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()){
      var pid=engine.process(new Request("health",null,null)).get("pid");
      var ready=new java.util.concurrent.CountDownLatch(1);var frames=new java.util.concurrent.CopyOnWriteArrayList<java.util.Map<String,Object>>();
      String id=java.util.UUID.randomUUID().toString();
      var job=tasks.submit(()->engine.stream(new Request("synthesize-live",null,"第一句。",id),frame->{frames.add(frame);if(Boolean.TRUE.equals(frame.get("ready")))ready.countDown();}));
      assertTrue(ready.await(5,java.util.concurrent.TimeUnit.SECONDS));assertFalse(job.isDone());
      assertThrows(IllegalArgumentException.class,()->engine.process(new Request("append-speech",null,"别人的正文",java.util.UUID.randomUUID().toString())));
      assertThrows(IllegalArgumentException.class,()->engine.process(new Request("append-speech",null,"改写第一句。",id)));
      assertEquals(true,engine.process(new Request("append-speech",null,"第一句。第二句。",id)).get("accepted"));assertFalse(job.isDone());
      assertEquals(true,engine.process(new Request("finish-speech",null,"第一句。第二句。第三句。",id)).get("accepted"));
      assertEquals(1,job.get(5,java.util.concurrent.TimeUnit.SECONDS).get("frames"));
      assertEquals(2,frames.size());assertEquals(pid,engine.process(new Request("health",null,null)).get("pid"));
    }
  }
  @Test void disconnectedStreamConsumerCancelsWithoutUnloadingResidentModel(){
    try(var engine=new LocalSpeechProcess(fixture(),JsonMapper.builder().build())){
      var pid=engine.process(new Request("health",null,null)).get("pid");
      var result=engine.stream(new Request("synthesize-stream",null,"slow",java.util.UUID.randomUUID().toString()),frame->{throw new IllegalStateException("consumer disconnected");});
      assertEquals(true,result.get("cancelled"));assertEquals(pid,engine.process(new Request("health",null,null)).get("pid"));
      var after=engine.stream(new Request("synthesize-stream",null,"下一句",java.util.UUID.randomUUID().toString()),frame->{});
      assertEquals(3,after.get("frames"));assertEquals("ready",engine.status().get("state"));
    }
  }
  @Test void streamingDeliversBeforeCompletionAndCancellationDrainsProtocolWithoutUnloading()throws Exception{
    try(var engine=new LocalSpeechProcess(fixture(),JsonMapper.builder().build());var tasks=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()){
      var pid=engine.process(new Request("health",null,null)).get("pid");
      var frames=new java.util.concurrent.CopyOnWriteArrayList<java.util.Map<String,Object>>();
      var first=new java.util.concurrent.CountDownLatch(1);
      String id=java.util.UUID.randomUUID().toString();
      var job=tasks.submit(()->engine.stream(new Request("synthesize-stream",null,"slow",id),frame->{frames.add(frame);first.countDown();}));
      assertTrue(first.await(5,java.util.concurrent.TimeUnit.SECONDS));assertFalse(job.isDone());assertEquals(0,frames.getFirst().get("sequence"));
      assertTrue(engine.cancel(id));assertEquals(true,job.get(5,java.util.concurrent.TimeUnit.SECONDS).get("cancelled"));
      assertEquals(pid,engine.process(new Request("health",null,null)).get("pid"));frames.clear();
      var completed=engine.stream(new Request("synthesize-stream",null,"完整回复",java.util.UUID.randomUUID().toString()),frames::add);
      assertEquals(3,frames.size());assertEquals(3,completed.get("frames"));assertEquals(true,completed.get("done"));
    }
  }
  List<String> fixture(){return List.of(Path.of(System.getProperty("java.home"),"bin","java").toString(),Path.of("backend/src/test/java/mailuo/workbench/ai/transcription/SpeechFixture.java").toAbsolutePath().toString());}
  @Test void cancellingActiveAndQueuedTasksKeepsWorkerResidentAndReleasesChannel()throws Exception{
    try(var process=new LocalSpeechProcess(fixture(),JsonMapper.builder().build());var tasks=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()){
      var before=process.process(new Request("health",null,null));String id=java.util.UUID.randomUUID().toString();
      var running=tasks.submit(()->process.process(new Request("synthesize",null,"slow",id)));
      for(int i=0;i<100&&!process.status().get("state").equals("busy");i++)Thread.sleep(20);
      assertTrue(process.cancel(id));assertEquals(true,running.get(5,java.util.concurrent.TimeUnit.SECONDS).get("cancelled"));
      assertEquals(before.get("pid"),process.process(new Request("health",null,null)).get("pid"));
      String early=java.util.UUID.randomUUID().toString();assertFalse(process.cancel(early));
      assertEquals(true,process.process(new Request("synthesize",null,"must not start",early)).get("cancelled"));
      String first=java.util.UUID.randomUUID().toString(),queued=java.util.UUID.randomUUID().toString();
      var slow=tasks.submit(()->process.process(new Request("synthesize",null,"slow",first)));
      for(int i=0;i<100&&!process.status().get("state").equals("busy");i++)Thread.sleep(20);
      var waiting=tasks.submit(()->process.process(new Request("synthesize",null,"queued",queued)));
      for(int i=0;i<100&&((Number)process.status().get("queued")).intValue()<2;i++)Thread.sleep(20);
      assertTrue(process.cancel(queued));assertEquals(true,waiting.get(5,java.util.concurrent.TimeUnit.SECONDS).get("cancelled"));assertTrue(process.cancel(first));slow.get(5,java.util.concurrent.TimeUnit.SECONDS);
      assertEquals(before.get("pid"),process.process(new Request("health",null,null)).get("pid"));
    }
  }
  @Test void startupWarmsBothEnginesWithoutBlockingStartup()throws Exception{
    try(var engines=new mailuo.workbench.ai.transcription.adapter.out.LocalSpeechEngines(fixture(),fixture(),JsonMapper.builder().build())){
      long start=System.nanoTime();engines.warmupAsync();assertTrue(System.nanoTime()-start<java.util.concurrent.TimeUnit.SECONDS.toNanos(1));
      for(int i=0;i<200;i++){
        var status=engines.process(new Request("status",null,null));
        if(((java.util.Map<?,?>)status.get("recognition")).get("state").equals("ready")&&((java.util.Map<?,?>)status.get("synthesis")).get("state").equals("ready"))break;
        Thread.sleep(50);
      }
      assertEquals("ready",((java.util.Map<?,?>)engines.process(new Request("status",null,null)).get("synthesis")).get("state"));
      assertEquals(2,((Number)engines.process(new Request("health",null,null)).get("sequence")).intValue());
    }
  }
  @Test @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named = "mailuo.speech.real", matches = "true")
  void actualOfflineQwenRunsThroughJavaAdapter() throws Exception {
    var command = List.of("wsl.exe", "-e", "env", "MAILUO_SPEECH_DEVICE=cpu",
        "/mnt/e/AI/tools/mailuo-speech/venv/bin/python", "-u", "/mnt/e/mailuo-workbench/backend/speech/qwen_worker.py");
    try (var process = new LocalSpeechProcess(command, JsonMapper.builder().build())) {
      var audio = java.util.Base64.getEncoder().encodeToString(java.nio.file.Files.readAllBytes(
          Path.of("acceptance/离线语音/2026-11-24/官方中文样例.wav")));
      var result = process.process(new Request("recognize", audio, null));
      assertTrue(result.get("text").toString().contains("交易几乎停滞"));
      assertEquals("Qwen3-ASR-0.6B", result.get("model"));
      java.nio.file.Files.writeString(Path.of("acceptance/离线语音/2026-11-24/Java真实识别.json"), JsonMapper.builder().build().writeValueAsString(result));
    }
  }
  @Test void rejectsBusinessCommandsAndOversizedInputs() {
    assertThrows(IllegalArgumentException.class, () -> new Request("register", null, "签合同"));
    assertThrows(IllegalArgumentException.class, () -> new Request("recognize", "x".repeat(2_000_001), null));
    assertThrows(IllegalArgumentException.class, () -> new Request("synthesize", null, " "));
  }
  @Test void workerRemainsResidentAndProtocolReturnsTechnicalData() {
    var java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
    var source = Path.of("backend/src/test/java/mailuo/workbench/ai/transcription/SpeechFixture.java").toAbsolutePath().toString();
    try (var process = new LocalSpeechProcess(List.of(java, source), JsonMapper.builder().build())) {
      assertEquals(1, ((Number)process.process(new Request("health", null, null)).get("sequence")).intValue());
      assertEquals(2, ((Number)process.process(new Request("health", null, null)).get("sequence")).intValue());
    }
  }
}
