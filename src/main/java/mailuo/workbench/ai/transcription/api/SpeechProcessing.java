package mailuo.workbench.ai.transcription.api;

/** 离线语音技术能力。调用方先裁决业务资源权限；结果不直接写入业务。 */
public interface SpeechProcessing {
  final class Unavailable extends RuntimeException {
    public Unavailable(String message) { super(message); }
    public Unavailable(String message, Throwable cause) { super(message, cause); }
  }
  final class Busy extends RuntimeException { public Busy() { super("语音引擎正在处理，请稍后重试"); } }
  record Request(String operation, String audio, String text, String requestId, String context, SpeechVoice voice) {
    public Request(String operation, String audio, String text, String requestId, String context) { this(operation,audio,text,requestId,context,null); }
    public Request(String operation, String audio, String text) { this(operation, audio, text, null, null); }
    public Request(String operation, String audio, String text, String requestId) { this(operation,audio,text,requestId,null); }
    public Request {
      if (operation == null || !java.util.Set.of("recognize", "synthesize", "synthesize-stream", "synthesize-live", "append-speech", "finish-speech", "health", "warmup", "warmup-tts", "status", "cancel").contains(operation))
        throw new IllegalArgumentException("不支持的语音操作");
      if ("recognize".equals(operation) && (audio == null || audio.isBlank() || audio.length() > 2_000_000))
        throw new IllegalArgumentException("录音内容无效");
      if ("synthesize".equals(operation) && (text == null || text.isBlank() || text.length() > 500))
        throw new IllegalArgumentException("每次朗读请输入1至500字");
      if (java.util.Set.of("synthesize-stream","synthesize-live","append-speech","finish-speech").contains(operation) && (text == null || text.isBlank() || text.codePointCount(0,text.length()) > 5000 || requestId == null))
        throw new IllegalArgumentException("连续朗读须提供任务编号和1至5000字正文");
      if (requestId != null && !requestId.matches("[a-fA-F0-9-]{36}")) throw new IllegalArgumentException("语音任务编号无效");
      if ("cancel".equals(operation) && (text == null || !text.matches("[a-fA-F0-9-]{36}"))) throw new IllegalArgumentException("待停止语音任务编号无效");
      if(context!=null&&context.length()>3000)throw new IllegalArgumentException("语音术语上下文过长");
    }
    @Override public String toString() { return "SpeechRequest[operation=" + operation + "]"; }
  }
  /** JSON兼容值，具体模型的附加指标不侵入业务领域。 */
  java.util.Map<String, Object> process(Request request);
  /** 分组范围由会议入口裁决。通用语音请求不能自选或访问这个范围。 */
  default java.util.Map<String,Object> transcribeMeeting(Request recording, java.util.UUID scope, java.util.UUID chunkId) {
    throw new Unavailable("语音引擎不支持会议分人转写");
  }
  /** 同一任务按顺序发送PCM帧，最后返回完成帧；暂停播放无需取消推理。 */
  default java.util.Map<String,Object> stream(Request request, java.util.function.Consumer<java.util.Map<String,Object>> frames) {
    throw new Unavailable("语音引擎不支持连续朗读");
  }
  /** 管理员独立预览：调用方已核验权限，声线不写入公司配置。 */
  default java.util.Map<String,Object> preview(Request request,SpeechVoice voice,java.util.function.Consumer<java.util.Map<String,Object>> frames) {
    throw new Unavailable("语音引擎不支持独立试听");
  }
}
