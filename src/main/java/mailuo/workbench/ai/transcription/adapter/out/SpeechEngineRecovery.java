package mailuo.workbench.ai.transcription.adapter.out;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.*;
import java.util.function.Supplier;
import mailuo.workbench.ai.transcription.api.SpeechProcessing;

/** 一个引擎同一时间只有一次预热；空闲检查发现进程退出后按退避策略恢复。 */
final class SpeechEngineRecovery implements AutoCloseable {
  private final LocalSpeechProcess engine;
  private final Supplier<SpeechProcessing.Request> warmup;
  private final ScheduledExecutorService watchdog=Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("speech-watchdog").factory());
  private final ExecutorService tasks=Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("speech-recovery-",0).factory());
  private final long pollMillis, retryMillis;
  private CompletableFuture<Map<String,Object>> warming;
  private boolean closed,started;
  private long retryAt;
  private int failures,attempts;
  private String reason="startup";
  SpeechEngineRecovery(LocalSpeechProcess engine,Supplier<SpeechProcessing.Request> warmup,Duration poll,Duration retry) {
    this.engine=engine;this.warmup=warmup;pollMillis=poll.toMillis();retryMillis=retry.toMillis();
  }
  synchronized void start() {
    if(started||closed)return;started=true;
    recover("startup",true);
    watchdog.scheduleWithFixedDelay(()->{try{recover("failure",false);}catch(RuntimeException failure){System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING,"语音恢复检查失败",failure);}},pollMillis,pollMillis,TimeUnit.MILLISECONDS);
  }
  synchronized CompletableFuture<Map<String,Object>> recover(String why,boolean force) {
    var status=engine.status();
    if(closed||!Boolean.TRUE.equals(status.get("configured")))return CompletableFuture.completedFuture(Map.of("ready",false));
    if(warming!=null&&!warming.isDone())return warming;
    if(java.util.Set.of("ready","busy").contains(status.get("state")))return CompletableFuture.completedFuture(Map.of("ready",true));
    if(!force&&System.nanoTime()<retryAt)return warming==null?CompletableFuture.completedFuture(Map.of("ready",false)):warming;
    reason=why;attempts++;engine.markWarming();
    var result=new CompletableFuture<Map<String,Object>>();warming=result;
    tasks.execute(()->{
      try {
        var value=engine.process(warmup.get());
        synchronized(this){failures=0;retryAt=0;}
        result.complete(value);
      } catch(RuntimeException failure) {
        synchronized(this){if(closed){result.completeExceptionally(failure);return;}}
        engine.markFailed(failure);
        synchronized(this){failures++;retryAt=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(Math.min(120_000,retryMillis*(1L<<Math.min(failures-1,5))));}
        result.completeExceptionally(failure);
        System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING,"语音自动恢复失败，已安排重试",failure);
      }
    });
    return result;
  }
  void awaitReady() {
    try { recover("failure",true).get(180,TimeUnit.SECONDS); }
    catch(InterruptedException failure){Thread.currentThread().interrupt();throw new SpeechProcessing.Unavailable("等待语音恢复被中断",failure);}
    catch(ExecutionException failure){if(failure.getCause() instanceof RuntimeException cause)throw cause;throw new SpeechProcessing.Unavailable("语音恢复失败",failure);}
    catch(TimeoutException failure){throw new SpeechProcessing.Unavailable("语音恢复超时，请检查服务器诊断日志",failure);}
  }
  synchronized Map<String,Object> status() {return Map.of("recovering",warming!=null&&!warming.isDone(),"recoveryReason",reason,"recoveryAttempt",attempts,"retryInMs",Math.max(0,TimeUnit.NANOSECONDS.toMillis(retryAt-System.nanoTime())));}
  @Override public synchronized void close(){closed=true;watchdog.shutdownNow();tasks.shutdown();}
}
