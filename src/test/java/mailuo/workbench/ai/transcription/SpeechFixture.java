package mailuo.workbench.ai.transcription;

/** 隔离协议测试用进程；模型质量与性能由真实千问实测单独记录。 */
public class SpeechFixture {
  public static void main(String[] args) throws Exception {
    var input = new java.io.BufferedReader(new java.io.InputStreamReader(System.in));
    var sequence = new java.util.concurrent.atomic.AtomicInteger();
    var active = new java.util.concurrent.atomic.AtomicReference<Thread>();
    var textDone = new java.util.concurrent.atomic.AtomicReference<java.util.concurrent.CountDownLatch>();
    for(String line;(line=input.readLine())!=null;){
      if(line.contains("\"operation\":\"cancel\"")){var running=active.get();if(running!=null)running.interrupt();continue;}
      if(line.contains("\"operation\":\"append-speech\""))continue;
      if(line.contains("\"operation\":\"finish-speech\"")){textDone.get().countDown();continue;}
      if(line.contains("synthesize-live")){
        var done=new java.util.concurrent.CountDownLatch(1);textDone.set(done);
        var worker=new Thread(()->{
          try{
            System.out.println("{\"ok\":true,\"done\":false,\"ready\":true}");
            if(!done.await(5,java.util.concurrent.TimeUnit.SECONDS))throw new IllegalStateException("text never finished");
            System.out.println("{\"ok\":true,\"done\":false,\"sequence\":0,\"pcm\":\"AAA=\",\"sampleRate\":24000,\"voiceProfile\":\"fixture\"}");
            System.out.println("{\"ok\":true,\"done\":true,\"frames\":1,\"samples\":1}");
          }catch(InterruptedException stopped){System.out.println("{\"ok\":true,\"done\":true,\"cancelled\":true}");}
        });active.set(worker);worker.start();continue;
      }
      if(line.contains("synthesize-stream")){
        var slow=line.contains("slow");
        var worker=new Thread(()->{
          try{
            for(int n=0;n<3;n++){System.out.println("{\"ok\":true,\"done\":false,\"sequence\":"+n+",\"pcm\":\"AAA=\",\"sampleRate\":24000,\"voiceProfile\":\"fixture\"}");Thread.sleep(slow?30_000:80);}
            System.out.println("{\"ok\":true,\"done\":true,\"frames\":3,\"samples\":3}");
          }catch(InterruptedException stopped){System.out.println("{\"ok\":true,\"done\":true,\"cancelled\":true}");}
        });active.set(worker);worker.start();
      }else if(line.contains("slow")){
        var worker=new Thread(()->{try{Thread.sleep(30_000);System.out.println("{\"ok\":true}");}catch(InterruptedException cancelled){System.out.println("{\"ok\":true,\"cancelled\":true,\"pid\":"+ProcessHandle.current().pid()+"}");}});
        active.set(worker);worker.start();
      }else System.out.println("{\"ok\":true,\"pid\":"+ProcessHandle.current().pid()+",\"sequence\":"+sequence.incrementAndGet()+"}");
    }
  }
}
