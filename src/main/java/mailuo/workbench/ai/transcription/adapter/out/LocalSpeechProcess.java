package mailuo.workbench.ai.transcription.adapter.out;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import mailuo.workbench.ai.transcription.api.SpeechProcessing;
import tools.jackson.databind.json.JsonMapper;

/** 单模型常驻；有界队列与任务级合作取消，取消不卸载权重。 */
public final class LocalSpeechProcess implements SpeechProcessing, AutoCloseable {
  private final List<String> command;
  private final JsonMapper json;
  private final ReentrantLock lock = new ReentrantLock(true);
  private final Semaphore capacity = new Semaphore(4);
  private final Object wire = new Object();
  private final LinkedHashMap<String,Long> cancelled = new LinkedHashMap<>();
  private final ConcurrentMap<String, Job> jobs = new ConcurrentHashMap<>();
  private final ExecutorService reads = Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("speech-result-", 0).factory());
  private volatile Process process;
  private BufferedReader input;
  private BufferedWriter output;
  private volatile String state;
  private volatile String device="unknown";
  private volatile boolean closed;
  private volatile Job active;
  private final SpeechProcessDiagnostics diagnostics;
  private static final class Job {
    final String id; final CompletableFuture<Void> done = new CompletableFuture<>();
    volatile boolean cancelled, started;
    Future<Map<String,Object>> response;
    boolean live, textComplete;
    String text;
    Job(String id) { this.id = id; }
  }

  public LocalSpeechProcess(List<String> command, JsonMapper json) {
    this(command,json,"speech",null);
  }
  LocalSpeechProcess(List<String> command,JsonMapper json,String name,java.nio.file.Path diagnosticDirectory) {
    this.command = List.copyOf(command); this.json = json;
    diagnostics=new SpeechProcessDiagnostics(name,diagnosticDirectory);
    state = command.isEmpty() ? "unconfigured" : "idle";
  }

  public Map<String,Object> status() {
    var worker=process;
    if(worker!=null&&!worker.isAlive()){
      synchronized(wire){if(!closed&&process==worker&&state.equals("ready"))state="failed";}
    }
    return Map.of("state",state,"configured",!command.isEmpty(),"queued",jobs.size(),"processId",worker==null||!worker.isAlive()?0:worker.pid(),"device",device,"lastFailure",diagnostics.lastFailure());
  }
  public void markWarming() { if (!command.isEmpty()) state="warming"; }
  void markFailed(Throwable failure){if(!closed&&!state.equals("failed")){state="failed";diagnostics.event("warmup_failure",process==null?0:process.pid(),"warmup-tts","none",failure);}}

  public boolean cancel(String id) {
    Job job;
    synchronized (wire) {
      job=jobs.get(id);
      if(job==null){cancelled.put(id,System.nanoTime());while(cancelled.size()>256)cancelled.remove(cancelled.keySet().iterator().next());return false;}
      job.cancelled = true;
      if (active == job && job.started && process != null && process.isAlive()) {
        try { write(Map.of("operation","cancel","requestId",id)); } catch (IOException ignored) {}
      }
    }
    try { job.done.get(10, TimeUnit.SECONDS); }
    catch (InterruptedException failure) { Thread.currentThread().interrupt(); }
    catch (TimeoutException failure) {
      // 合作取消失效时回收卡住的进程，不能谎报已释放并让后续请求一直占用。
      synchronized (wire) {
        if (active == job) {
          // 强制回收后，作业不再等待旧进程管道或下游回调结束。
          stop("cancel_timeout",failure);
          if (job.response != null) job.response.cancel(true);
        }
      }
      try{job.done.get(2,TimeUnit.SECONDS);}catch(Exception unfinished){throw new SpeechProcessing.Unavailable("语音任务停止尚未确认，请稍后重试",unfinished);}
    }
    catch (ExecutionException ignored) {}
    return true;
  }

  @Override @SuppressWarnings("unchecked")
  public Map<String,Object> process(Request request) {
    if(request.operation().startsWith("synthesize-") )throw new IllegalArgumentException("连续朗读必须逐帧接收");
    if(request.operation().equals("append-speech")||request.operation().equals("finish-speech"))return updateText(request);
    return execute(request, null);
  }
  @Override public Map<String,Object> stream(Request request, java.util.function.Consumer<Map<String,Object>> frames) {
    if(!Set.of("synthesize-stream","synthesize-live").contains(request.operation()))throw new IllegalArgumentException("连续朗读操作无效");
    return execute(request, frames);
  }
  private Map<String,Object> execute(Request request, java.util.function.Consumer<Map<String,Object>> frames) {
    return execute(request, frames, null, null);
  }
  @Override public Map<String,Object> transcribeMeeting(Request recording, UUID scope, UUID chunkId) {
    if (!"recognize".equals(recording.operation())) throw new IllegalArgumentException("会议录音操作无效");
    return execute(recording, null, Objects.requireNonNull(scope), Objects.requireNonNull(chunkId));
  }
  private Map<String,Object> execute(Request request, Consumer<Map<String,Object>> frames, UUID scope, UUID chunkId) {
    if (request.operation().equals("status")) return status();
    if (request.operation().equals("cancel")) return Map.of("cancelled",cancel(request.text()));
    if (closed || command.isEmpty()) throw new SpeechProcessing.Unavailable("服务器尚未配置可用的离线语音引擎");
    if (!capacity.tryAcquire()) throw new SpeechProcessing.Busy();
    var job = new Job(request.requestId() == null ? UUID.randomUUID().toString() : request.requestId());
    job.live=request.operation().equals("synthesize-live");job.text=request.text();
    synchronized(wire){
      var stopped=cancelled.remove(job.id);
      if(stopped!=null&&System.nanoTime()-stopped<TimeUnit.MINUTES.toNanos(2)){capacity.release();return Map.of("cancelled",true);}
      if (jobs.putIfAbsent(job.id,job) != null) { capacity.release(); throw new IllegalArgumentException("语音任务编号重复"); }
    }
    boolean acquired=false;
    try {
      long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(25);
      while (!(acquired=lock.tryLock(100,TimeUnit.MILLISECONDS))) {
        if (job.cancelled || closed) return Map.of("cancelled",true);
        if (System.nanoTime()>deadline) throw new SpeechProcessing.Busy();
      }
      if (job.cancelled || closed) return Map.of("cancelled",true);
      synchronized (wire) {
        if (job.cancelled || closed) return Map.of("cancelled",true);
        if (process == null || !process.isAlive()) {
          var builder = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.INHERIT);
          builder.environment().keySet().removeIf(key -> !Set.of("PATH","SYSTEMROOT","WINDIR","TEMP","TMP","HOME","LANG").contains(key.toUpperCase(Locale.ROOT)));
          builder.environment().put("HF_HUB_OFFLINE","1");
          process=builder.start(); input=process.inputReader(StandardCharsets.UTF_8); output=process.outputWriter(StandardCharsets.UTF_8);
          var started=process;
          diagnostics.event("started",started.pid(),request.operation(),job.id,null);
          started.onExit().thenAccept(exited->{
            synchronized(wire){
              if(!closed&&process==exited){state="failed";diagnostics.event("unexpected_exit",exited.pid(),"exit_code="+exited.exitValue(),job.id,null);}
            }
          });
        }
        state=request.operation().startsWith("warmup")?"warming":"busy"; active=job;
        if (scope == null) {
          write(new Request(request.operation(),request.audio(),request.text(),job.id,request.context(),request.voice()));
        } else {
          write(Map.of("operation","recognize-meeting","audio",request.audio(),"requestId",job.id,
              "context",Objects.requireNonNullElse(request.context(),""),"scope",scope,"chunkId",chunkId));
        }
        var reader=input;
        job.response=reads.submit(()->readResponse(job,reader,frames));
        job.started=true;
      }
      var result=new LinkedHashMap<>(job.response.get(frames==null?150:1200,TimeUnit.SECONDS));
      if(!Boolean.TRUE.equals(result.get("ok")))throw new SpeechProcessing.Unavailable("语音处理失败，请检查语音引擎运行环境");
      if(result.get("device") instanceof String selectedDevice)device=selectedDevice;
      result.remove("ok");
      if(request.operation().startsWith("warmup"))diagnostics.event("ready",process==null?0:process.pid(),request.operation(),job.id,null);
      return result;
    } catch (SpeechProcessing.Busy busy) { throw busy;
    } catch (Exception failure) {
      if(acquired){stop("processing_failure",failure);if(!closed)state="failed";}
      if(failure instanceof InterruptedException)Thread.currentThread().interrupt();
      if(failure instanceof SpeechProcessing.Unavailable expected)throw expected;
      throw new SpeechProcessing.Unavailable("离线语音引擎不可用或处理超时",failure);
    } finally {
      if(job.response!=null&&!job.response.isDone())job.response.cancel(true);
      if(acquired){active=null;if(!closed&&!state.equals("failed"))state="ready";lock.unlock();}
      jobs.remove(job.id,job);capacity.release();job.done.complete(null);
    }
  }

  @SuppressWarnings("unchecked")
  private Map<String,Object> readResponse(Job job, BufferedReader reader, Consumer<Map<String,Object>> frames) throws IOException {
    boolean deliveryFailed=false;
    while(active==job){
      var line=new StringBuilder();
      int c;
      while((c=reader.read())!=-1&&c!='\n') {
        if(line.length()>=8_000_000)throw new IOException("语音结果超出协议大小");
        line.append((char)c);
      }
      if(c==-1)throw new EOFException("语音进程提前结束");
      Map<String,Object> frame=json.readValue(line.toString(),Map.class);
      if(frames==null||!Boolean.FALSE.equals(frame.get("done"))){
        if(deliveryFailed)return Map.of("ok",true,"cancelled",true,"done",true);
        return frame;
      }
      if(!job.cancelled&&!deliveryFailed)try{frames.accept(frame);}catch(RuntimeException failure){
        // 合作取消继续读至确认；旧回调不得向随后启动的引擎写命令。
        deliveryFailed=true;
        synchronized(wire){
          if(active==job&&!job.cancelled&&process!=null)write(Map.of("operation","cancel","requestId",job.id));
        }
      }
    }
    throw new CancellationException();
  }

  private void write(Object value)throws IOException {
    output.write(json.writeValueAsString(value));output.newLine();output.flush();
  }
  private Map<String,Object> updateText(Request request) {
    synchronized(wire) {
      var job=jobs.get(request.requestId());
      if(job==null||active!=job||!job.live||!job.started||job.cancelled||process==null||!process.isAlive())
        throw new IllegalArgumentException("连续朗读任务未就绪或已结束");
      if(!request.text().startsWith(job.text)||(job.textComplete&&!request.text().equals(job.text)))
        throw new IllegalArgumentException("连续朗读正文只能在原文之后追加");
      boolean complete=request.operation().equals("finish-speech");
      if(job.textComplete||(!complete&&job.text.equals(request.text())))return Map.of("accepted",true);
      try{write(request);}catch(IOException failure){throw new SpeechProcessing.Unavailable("连续朗读追加文字失败",failure);}
      job.text=request.text();job.textComplete=complete;
      return Map.of("accepted",true);
    }
  }
  private void stop(String reason,Throwable failure) {
    synchronized(wire) {
      if(process!=null){
        var stopped=process;process=null;
        diagnostics.event(reason,stopped.pid(),active==null?"none":(active.live?"synthesize-live":"request"),active==null?"none":active.id,failure);
        try { if(active!=null&&active.started)write(Map.of("operation","cancel","requestId",active.id)); }catch(IOException ignored){}
        stopped.destroyForcibly();
        try { if(output!=null)output.close(); }catch(IOException ignored){}
      }
    }
  }
  @Override public void close() { closed=true;state="closed";jobs.values().forEach(job->job.cancelled=true);stop("service_close",null);reads.shutdownNow();diagnostics.close(); }
}
