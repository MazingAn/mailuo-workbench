package mailuo.workbench.ai.transcription.adapter.out;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import mailuo.workbench.ai.transcription.api.*;
import tools.jackson.databind.json.JsonMapper;

class SpeechEngineRecoveryTests {
  @TempDir Path directory;
  List<String> command(String name,String... flags){
    var result=new ArrayList<>(List.of(Path.of(System.getProperty("java.home"),"bin","java").toString(),Path.of("src/test/java/mailuo/workbench/ai/transcription/SpeechRecoveryFixture.java").toAbsolutePath().toString(),directory.resolve(name).toString()));
    result.addAll(List.of(flags));return result;
  }
  LocalSpeechEngines engine(String... flags){return new LocalSpeechEngines(command("asr"),command("tts",flags),JsonMapper.builder().build(),false,
      ()->new SpeechVoice("qwen3-vivian-workplace-v1","vivian","Vivian","style",1),directory.resolve("diagnostics"),Duration.ofMillis(40),Duration.ofMillis(80));}
  @SuppressWarnings("unchecked") Map<String,Object> status(LocalSpeechEngines engine,String name){return (Map<String,Object>)engine.process(new SpeechProcessing.Request("status",null,null)).get(name);}
  void ready(LocalSpeechEngines engine)throws Exception{long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);while(!status(engine,"synthesis").get("state").equals("ready")){assertTrue(System.nanoTime()<until,"恢复未完成");Thread.sleep(25);}}
  String diagnostics()throws Exception{try(var paths=Files.list(directory.resolve("diagnostics"))){var out=new StringBuilder();for(var path:paths.filter(p->p.toString().endsWith(".log")).toList())out.append(Files.readString(path));return out.toString();}}
  @Test void exitedWorkerRecoversAutomaticallyAndConcurrentWarmupsShareOneNewProcess()throws Exception{
    try(var engine=engine();var tasks=Executors.newVirtualThreadPerTaskExecutor()){
      engine.warmupAsync();ready(engine);
      long original=((Number)status(engine,"synthesis").get("processId")).longValue();
      var asr=status(engine,"recognition").get("processId");
      ProcessHandle.of(original).orElseThrow().destroyForcibly();
      long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
      while(((Number)status(engine,"synthesis").get("processId")).longValue()==original||!Boolean.TRUE.equals(status(engine,"synthesis").get("recovering"))){assertTrue(System.nanoTime()<until);Thread.sleep(10);}
      var requests=new ArrayList<Future<?>>();for(int i=0;i<8;i++)requests.add(tasks.submit(()->engine.process(new SpeechProcessing.Request("warmup-tts",null,null))));
      for(var request:requests)request.get(15,TimeUnit.SECONDS);ready(engine);
      assertNotEquals(original,status(engine,"synthesis").get("processId"));assertEquals(asr,status(engine,"recognition").get("processId"));
      assertEquals(2,Files.readAllLines(directory.resolve("tts")).size(),"恢复与并发请求不能重复启动或预热");
      var forged=new SpeechVoice("qwen3-serena-preview-v1","serena","Serena","style",1);
      var input=new SpeechProcessing.Request("synthesize-stream",null,"测试",UUID.randomUUID().toString(),null,forged);
      assertEquals("qwen3-vivian-workplace-v1",engine.stream(input,frame->{}).get("voiceProfile"));
      assertEquals(forged.id(),engine.preview(new SpeechProcessing.Request("synthesize-stream",null,"测试",UUID.randomUUID().toString()),forged,frame->{}).get("voiceProfile"));
      assertEquals("qwen3-vivian-workplace-v1",engine.stream(new SpeechProcessing.Request("synthesize-stream",null,"测试",UUID.randomUUID().toString()),frame->{}).get("voiceProfile"));
      assertTrue(diagnostics().contains("unexpected_exit"));
    }
  }
  @Test void failedStartupRetriesWithoutUserRequestAndRecordsCause()throws Exception{
    try(var engine=engine("fail-once")){
      engine.warmupAsync();ready(engine);
      assertEquals(2,Files.readAllLines(directory.resolve("tts")).size());
      assertTrue(((Number)status(engine,"synthesis").get("recoveryAttempt")).intValue()>=2);
      assertTrue(diagnostics().contains("processing_failure"));assertTrue(diagnostics().contains("EOFException"));
    }
  }
  @Test void uncooperativeCancellationReclaimsAndRestoresOnlyItsEngine()throws Exception{
    try(var engine=engine();var tasks=Executors.newVirtualThreadPerTaskExecutor()){
      engine.warmupAsync();ready(engine);long original=((Number)status(engine,"synthesis").get("processId")).longValue();
      String id=UUID.randomUUID().toString();var first=new CountDownLatch(1);
      var request=tasks.submit(()->engine.stream(new SpeechProcessing.Request("synthesize-stream",null,"ignore-cancel",id),frame->first.countDown()));
      assertTrue(first.await(5,TimeUnit.SECONDS));engine.process(new SpeechProcessing.Request("cancel",null,id));
      assertThrows(ExecutionException.class,()->request.get(5,TimeUnit.SECONDS));ready(engine);
      assertNotEquals(original,((Number)status(engine,"synthesis").get("processId")).longValue());
      assertTrue(diagnostics().contains("cancel_timeout"));assertEquals(0,status(engine,"synthesis").get("queued"));
    }
  }

  @Test void lateFailedCallbackCannotHoldTheQueueOrCancelTheReplacementWorker()throws Exception {
    try(var engine=engine("track-cancels");var tasks=Executors.newVirtualThreadPerTaskExecutor()) {
      engine.warmupAsync();ready(engine);
      var recognitionPid=engine.process(new SpeechProcessing.Request("health",null,null)).get("pid");
      String id=UUID.randomUUID().toString();
      var reader=new CompletableFuture<Thread>();
      var releaseCallback=new CompletableFuture<Void>();
      var oldRequest=tasks.submit(()->engine.stream(new SpeechProcessing.Request("synthesize-stream",null,"ignore-cancel",id),frame->{
        reader.complete(Thread.currentThread());
        releaseCallback.join();
        throw new IllegalStateException("旧客户端连接已关闭");
      }));
      try {
        var oldReader=reader.get(5,TimeUnit.SECONDS);
        assertEquals(true,engine.process(new SpeechProcessing.Request("cancel",null,id)).get("cancelled"));
        assertThrows(ExecutionException.class,()->oldRequest.get(2,TimeUnit.SECONDS));
        ready(engine);
        assertEquals(0,status(engine,"synthesis").get("queued"));
        var replacement=((Number)status(engine,"synthesis").get("processId")).longValue();
        releaseCallback.complete(null);
        assertTrue(oldReader.join(Duration.ofSeconds(3)));
        var next=engine.stream(new SpeechProcessing.Request("synthesize-stream",null,"下一句",UUID.randomUUID().toString()),frame->fail("测试引擎仅发结束帧"));
        assertEquals(replacement,((Number)next.get("pid")).longValue());
        assertEquals("qwen3-vivian-workplace-v1",next.get("voiceProfile"));
        var cancels=Files.readAllLines(directory.resolve("tts.cancels"));
        assertTrue(cancels.stream().anyMatch(line->line.contains(id)));
        assertFalse(cancels.stream().anyMatch(line->line.startsWith(replacement+" ")));
        assertEquals(recognitionPid,engine.process(new SpeechProcessing.Request("health",null,null)).get("pid"));
      } finally {
        releaseCallback.complete(null);
      }
    }
  }
}
