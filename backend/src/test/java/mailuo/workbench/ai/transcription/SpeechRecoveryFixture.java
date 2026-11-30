package mailuo.workbench.ai.transcription;

import java.nio.file.*;
import java.nio.charset.StandardCharsets;

/** 隔离的真实子进程，可模拟启动失败和不合作取消，不占用GPU。 */
public class SpeechRecoveryFixture {
  public static void main(String[] args)throws Exception {
    Path events=Path.of(args[0]);
    var input=new java.io.BufferedReader(new java.io.InputStreamReader(System.in,StandardCharsets.UTF_8));
    for(String line; (line=input.readLine())!=null;){
      if(line.contains("\"operation\":\"cancel\"")){
        if(args.length>1&&args[1].equals("track-cancels"))
          Files.writeString(Path.of(events+".cancels"),ProcessHandle.current().pid()+" "+line+"\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND);
        continue;
      }
      if(line.contains("warmup")){
        Files.writeString(events,"warm "+ProcessHandle.current().pid()+"\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND);
        if(args.length>1&&args[1].equals("fail-once")&&!Files.exists(Path.of(args[0]+".failed"))){Files.writeString(Path.of(args[0]+".failed"),"failed");System.exit(73);}
        Thread.sleep(80);
      }
      if(line.contains("ignore-cancel")){
        System.out.println("{\"ok\":true,\"done\":false,\"sequence\":0,\"pcm\":\"AAA=\",\"sampleRate\":24000,\"voiceProfile\":\"fixture\"}");
        new Thread(()->{try{Thread.sleep(60000);}catch(InterruptedException ignored){}}).start();continue;
      }
      var match=java.util.regex.Pattern.compile("\\\"id\\\":\\\"([^\\\"]+)\\\"").matcher(line);
      String voice=match.find()?match.group(1):"none";
      System.out.println("{\"ok\":true,\"pid\":"+ProcessHandle.current().pid()+",\"voiceProfile\":\""+voice+"\"}");
    }
  }
}
