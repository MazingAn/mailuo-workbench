package mailuo.workbench.ai.transcription.port.out;

import java.time.Instant;
import mailuo.workbench.ai.transcription.domain.VoiceConfiguration;

public interface VoiceConfigurationStore {
  VoiceConfiguration read();
  VoiceConfiguration save(String speaker, long expectedVersion, String actor, Instant at);
}
