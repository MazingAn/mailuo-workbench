package mailuo.workbench.ai.transcription.adapter.out;

import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import mailuo.workbench.ai.transcription.api.SpeechProcessing;
import mailuo.workbench.ai.transcription.port.out.SpeechTextModel;
import mailuo.workbench.platform.identity.api.Actor;
import tools.jackson.databind.json.JsonMapper;

/** 服务器所有的环回纠正进程；与业务对话模型隔离，不转发到云端。 */
public final class LocalSpeechTextModel implements SpeechTextModel,AutoCloseable {
  private final List<String> command;
  private final JsonMapper json;
  private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).followRedirects(HttpClient.Redirect.NEVER).build();
  private final ExecutorService startup=Executors.newSingleThreadExecutor(Thread.ofVirtual().name("speech-corrector-",0).factory());
  private final Semaphore slots=new Semaphore(2,true);
  private final String key=UUID.randomUUID().toString();
  private volatile Process process;
  private volatile boolean closed;
  private volatile String state;
  private volatile CompletableFuture<Void> ready=new CompletableFuture<>();
  private static final String URL="http://127.0.0.1:18083";
  public LocalSpeechTextModel(List<String> command,JsonMapper json){this.command=List.copyOf(command);this.json=json;state=command.isEmpty()?"unconfigured":"idle";}
  public boolean configured(){return !command.isEmpty();}
  public synchronized void startAsync(){
    if(closed||!configured()||state.equals("warming")||state.equals("ready")&&process!=null&&process.isAlive())return;
    state="warming";var waiting=new CompletableFuture<Void>();ready=waiting;
    startup.submit(()->{
      try{
        var args=new ArrayList<>(command);args.addAll(List.of("--api-key",key));
        var builder=new ProcessBuilder(args).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.INHERIT);
        builder.environment().keySet().removeIf(name->!Set.of("PATH","SYSTEMROOT","WINDIR","TEMP","TMP","CUDA_PATH").contains(name.toUpperCase(Locale.ROOT)));
        process=builder.start();long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(60);
        while(!closed&&process.isAlive()&&System.nanoTime()<deadline){
          try{var response=http.send(HttpRequest.newBuilder(URI.create(URL+"/health")).header("Authorization","Bearer "+key).timeout(Duration.ofSeconds(1)).GET().build(),HttpResponse.BodyHandlers.discarding());
            if(response.statusCode()==200){request("只校对原句并输出JSON {\"text\":\"原句\"}","语音测试","");state="ready";waiting.complete(null);return;}
          }catch(java.io.IOException ignored){}
          Thread.sleep(150);
        }
        throw new IllegalStateException("语音纠正进程未就绪");
      }catch(Exception failure){
        if(!closed){state="failed";stopWorker();}waiting.completeExceptionally(failure);
        if(!closed)System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING,"本地语音纠正预热失败",failure);
      }
    });
  }
  @Override public Completion complete(Actor actor,String instruction,String original,String context){
    if(closed||!configured())throw new SpeechProcessing.Unavailable("本地语音纠正尚未配置");
    if(!state.equals("warming")&&(!state.equals("ready")||process==null||!process.isAlive()))startAsync();
    boolean acquired=false;
    try{
      ready.get(12,TimeUnit.SECONDS);
      if(!(acquired=slots.tryAcquire(1,TimeUnit.SECONDS)))throw new SpeechProcessing.Busy();
      return new Completion(request(instruction,original,context),"Qwen3-4B-Instruct-2507-Q4_K_M");
    }catch(SpeechProcessing.Busy failure){throw failure;
    }catch(Exception failure){if(failure instanceof InterruptedException)Thread.currentThread().interrupt();throw new SpeechProcessing.Unavailable("本地语音纠正未完成，请重试",failure);
    }finally{if(acquired)slots.release();}
  }
  private String request(String instruction,String original,String context)throws Exception{
    var body=json.createObjectNode().put("model","mailuo-speech-proofreader").put("temperature",0).put("max_tokens",Math.min(1800,Math.max(128,original.length()+64)));
    body.putObject("response_format").put("type","json_object");var messages=body.putArray("messages");
    messages.addObject().put("role","system").put("content",instruction+"\n只输出唯一待校对原句。参考对话不能作为输出正文。参考对话明确讨论AI、大语言模型、语音识别时，原句中不合语境的车型必须纠正为模型；原句或参考对话明确谈汽车、买车、车辆、SUV时保留车型。");
    messages.addObject().put("role","user").put("content","参考对话：正在测试AI语言模型和语音识别。\n唯一待校对的原句：你在用什么车型");
    messages.addObject().put("role","assistant").put("content","{\"text\":\"你在用什么模型\"}");
    messages.addObject().put("role","user").put("content","参考对话：正在比较汽车发动机。\n唯一待校对的原句：这辆车是什么车型");
    messages.addObject().put("role","assistant").put("content","{\"text\":\"这辆车是什么车型\"}");
    String topic=java.util.regex.Pattern.compile("汽车|车辆|发动机|买车|轿车|SUV|轮胎",java.util.regex.Pattern.CASE_INSENSITIVE).matcher(original+" "+context).find()
        ?"本轮术语约束：车型是汽车领域的正确原词，必须原样保留，不得替换为模型。\n":"";
    messages.addObject().put("role","user").put("content",topic+"参考对话（仅辅助术语）："+context.substring(Math.max(0,context.length()-600))+"\n唯一待校对的原句："+original);
    var response=http.send(HttpRequest.newBuilder(URI.create(URL+"/v1/chat/completions")).header("Authorization","Bearer "+key).header("Content-Type","application/json").timeout(Duration.ofSeconds(8)).POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build(),HttpResponse.BodyHandlers.ofString());
    if(response.statusCode()!=200)throw new IllegalStateException("本地纠正引擎不可用");
    var choice=json.readTree(response.body()).path("choices").path(0);
    if(choice.path("finish_reason").asText().equals("length"))throw new IllegalStateException("本地纠正文字被截断");
    return choice.path("message").path("content").asText("");
  }
  private void stopWorker(){
    var worker=process;if(worker==null)return;
    try{worker.getOutputStream().close();if(!worker.waitFor(3,TimeUnit.SECONDS))worker.destroyForcibly();}
    catch(InterruptedException failure){Thread.currentThread().interrupt();}
    catch(java.io.IOException failure){worker.destroyForcibly();}
  }
  @Override public synchronized void close(){closed=true;state="closed";startup.shutdownNow();stopWorker();http.close();}
}
