package mailuo.workbench.bootstrap.http;

import jakarta.servlet.http.HttpServletRequest;
import mailuo.workbench.ai.transcription.api.SpeechVoice;
import mailuo.workbench.ai.transcription.application.SpeechVoices;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.Identity;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
public final class SpeechVoiceController {
  private final SpeechVoices voices;
  private final Identity identity;
  public SpeechVoiceController(SpeechVoices voices, Identity identity) { this.voices = voices; this.identity = identity; }
  private Actor actor(HttpServletRequest request) { return identity.currentActor(BearerSessionToken.from(request.getHeader("Authorization"))); }
  @GetMapping("/api/v1/speech/voice")
  public ResponseEntity<SpeechVoice> current(HttpServletRequest request) { actor(request); return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(voices.current()); }
  @GetMapping("/api/v1/admin/speech/voice")
  public ResponseEntity<SpeechVoices.Settings> settings(HttpServletRequest request) { return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(voices.settings(actor(request))); }
  @PutMapping("/api/v1/admin/speech/voice")
  public SpeechVoice save(HttpServletRequest request, @RequestBody SpeechVoices.Selection input) { return voices.select(actor(request), input); }
}
