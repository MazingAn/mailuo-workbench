package mailuo.workbench.bootstrap.http;

import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import mailuo.workbench.ai.modelgateway.application.MeetingBudgets;
import mailuo.workbench.ai.transcription.api.SpeechProcessing;
import mailuo.workbench.business.meetings.application.SmartMeetings;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import mailuo.workbench.platform.identity.api.Identity;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.context.request.async.WebAsyncTask;

@RestController
@RequestMapping("/api/v1/meetings/{id}/transcribe")
public final class MeetingTranscriptionController {
  public record Chunk(String audio, String context, UUID chunkId) {}
  private final SmartMeetings meetings;
  private final Identity identity;
  private final SpeechProcessing speech;
  private final MeetingBudgets budgets;
  private final org.springframework.core.task.VirtualThreadTaskExecutor executor =
      new org.springframework.core.task.VirtualThreadTaskExecutor("meeting-transcribe-");

  public MeetingTranscriptionController(SmartMeetings meetings, Identity identity, SpeechProcessing speech, MeetingBudgets budgets) {
    this.meetings = meetings;
    this.identity = identity;
    this.speech = speech;
    this.budgets = budgets;
  }

  @PostMapping public WebAsyncTask<ResponseEntity<Map<String,Object>>> transcribe(
      @PathVariable String id, @RequestBody Chunk chunk, HttpServletRequest request) {
    var token = BearerSessionToken.from(request.getHeader("Authorization"));
    String employeeId = identity.currentActor(token).employeeId();
    if (chunk.chunkId() == null) throw new IllegalArgumentException("缺少录音块编号");
    var recording = new SpeechProcessing.Request("recognize", chunk.audio(), null, null, chunk.context());
    var scope = UUID.nameUUIDFromBytes((employeeId + "\0" + id).getBytes(StandardCharsets.UTF_8));
    return new WebAsyncTask<>(185_000L, executor, () -> {
      requireOpen(token, id, employeeId);
      var result = speech.transcribeMeeting(recording, scope, chunk.chunkId());
      requireOpen(token, id, employeeId);
      if (Boolean.TRUE.equals(result.get("chunkConflict"))) throw new IllegalStateException("同一录音块编号已用于其他录音");
      if (Boolean.TRUE.equals(result.get("chunkLimit"))) throw new IllegalStateException("会议录音块数量已达上限");
      if (result.get("audioMs") instanceof Number duration && !Boolean.TRUE.equals(result.get("cancelled")))
        budgets.recordAsr(scope, chunk.chunkId(), duration.longValue());
      return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
    });
  }

  private void requireOpen(String token, String id, String employeeId) {
    var actor = identity.currentActor(token);
    if (!employeeId.equals(actor.employeeId())) throw new mailuo.workbench.platform.identity.api.InvalidSessionException();
    if (meetings.read(actor, id).minutes() != null) throw new IllegalStateException("会议纪要已生成，不能继续转写");
  }

  @ExceptionHandler(SmartMeetings.Missing.class)
  public ResponseEntity<Map<String,String>> missing() {
    return ResponseEntity.status(HttpStatus.NOT_FOUND).cacheControl(CacheControl.noStore())
        .body(Map.of("code","MEETING_NOT_FOUND","message","找不到可访问的会议"));
  }
}
