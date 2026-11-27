package mailuo.workbench.bootstrap.http;

import java.util.Map;
import java.util.UUID;
import jakarta.servlet.http.HttpServletRequest;
import mailuo.workbench.ai.transcription.api.SpeechProcessing;
import mailuo.workbench.business.contracts.application.ContractIntakeDrafts;
import mailuo.workbench.platform.identity.api.Identity;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** 合同入口复用草稿的资源权限；语音引擎不取得合同写权限。 */
@RestController
@RequestMapping("/api/v1/contracts/intake/working-drafts/{id}/speech")
public final class ContractSpeechController {
  private final org.springframework.core.task.VirtualThreadTaskExecutor tasks =
      new org.springframework.core.task.VirtualThreadTaskExecutor("mailuo-speech-");
  private final Identity identity;
  private final ContractIntakeDrafts drafts;
  private final SpeechProcessing speech;
  public ContractSpeechController(Identity identity, ContractIntakeDrafts drafts, SpeechProcessing speech) {
    this.identity = identity; this.drafts = drafts; this.speech = speech;
  }
  @PostMapping
  public org.springframework.web.context.request.async.WebAsyncTask<ResponseEntity<Map<String,Object>>> process(@PathVariable UUID id, @RequestBody SpeechProcessing.Request input,
      HttpServletRequest request) {
    var token = BearerSessionToken.from(request.getHeader("Authorization"));
    var actor = identity.currentActor(token);
    if (drafts.get(actor, id).registered() != null) throw new IllegalStateException("合同已登记，请从履约跟进入口办理");
    return new org.springframework.web.context.request.async.WebAsyncTask<>(185_000L, tasks, () -> {
      var result = speech.process(input);
      // 长推理期间撤权或会话失效，不能继续把结果交付给原会话。
      var refreshed = identity.currentActor(token);
      if (drafts.get(refreshed, id).registered() != null) throw new IllegalStateException("合同已登记，请从履约跟进入口办理");
      return ResponseEntity.ok().header("Cache-Control", "no-store").body(result);
    });
  }
}
