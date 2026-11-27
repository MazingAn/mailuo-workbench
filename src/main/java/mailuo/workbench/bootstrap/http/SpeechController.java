package mailuo.workbench.bootstrap.http;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import mailuo.workbench.ai.transcription.api.SpeechProcessing;
import mailuo.workbench.platform.identity.api.Identity;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.context.request.async.WebAsyncTask;

/** 通用对话语音，不分配合同或其他业务对象。 */
@RestController
@RequestMapping("/api/v1/speech")
public final class SpeechController {
  private final Identity identity;
  private final SpeechProcessing speech;
  private final org.springframework.core.task.VirtualThreadTaskExecutor tasks = new org.springframework.core.task.VirtualThreadTaskExecutor("speech-");
  public SpeechController(Identity identity, SpeechProcessing speech) { this.identity = identity; this.speech = speech; }
  @PostMapping public WebAsyncTask<ResponseEntity<Map<String, Object>>> process(HttpServletRequest request, @RequestBody SpeechProcessing.Request input) {
    if(input.operation().startsWith("synthesize-"))throw new IllegalArgumentException("请使用连续朗读接口");
    var token = BearerSessionToken.from(request.getHeader("Authorization"));
    var owner = identity.currentActor(token).employeeId();
    // 客户端任务号按当前员工隔离；知道另一个员工的UUID也不能停止其任务。
    var id = input.requestId() == null ? null : scoped(owner, input.requestId());
    var scopedInput = new SpeechProcessing.Request(input.operation(), input.audio(),
        input.operation().equals("cancel") ? scoped(owner, input.text()) : input.text(), id,input.context());
    return new WebAsyncTask<>(185_000L, tasks, () -> {
      var result = speech.process(scopedInput);
      if (!owner.equals(identity.currentActor(token).employeeId())) throw new mailuo.workbench.platform.identity.api.InvalidSessionException();
      return ResponseEntity.ok().header("Cache-Control", "no-store").body(result);
    });
  }
  private static String scoped(String owner, String id) {
    return java.util.UUID.nameUUIDFromBytes((owner + "\0" + id).getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
  }
}
