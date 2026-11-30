package mailuo.workbench.bootstrap.wiring;

import java.util.List;
import mailuo.workbench.ai.transcription.adapter.out.LocalSpeechEngines;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
public class SpeechConfiguration {
  @Bean(initMethod="initialize")
  mailuo.workbench.ai.transcription.adapter.out.SqlVoiceConfigurationStore voiceConfigurationStore(mailuo.workbench.platform.persistence.api.RelationalDatabase db) {
    return new mailuo.workbench.ai.transcription.adapter.out.SqlVoiceConfigurationStore(db);
  }
  @Bean
  mailuo.workbench.ai.transcription.application.SpeechVoices speechVoices(mailuo.workbench.ai.transcription.adapter.out.SqlVoiceConfigurationStore store,mailuo.workbench.platform.identity.api.ResourceAccess access,java.time.Clock clock) {
    return new mailuo.workbench.ai.transcription.application.SpeechVoices(store,access,clock);
  }
  @Bean
  org.springframework.context.ApplicationListener<org.springframework.boot.context.event.ApplicationReadyEvent> warmSpeech(LocalSpeechEngines speech,mailuo.workbench.ai.transcription.adapter.out.LocalSpeechTextModel correction) {
    return event -> {speech.warmupAsync();correction.startAsync();};
  }
  @Bean(destroyMethod="close")
  mailuo.workbench.ai.transcription.adapter.out.LocalSpeechTextModel speechTextModel(@Value("${mailuo.speech.proofread-command:[]}")String command,JsonMapper json){
    return new mailuo.workbench.ai.transcription.adapter.out.LocalSpeechTextModel(List.of(json.readValue(command,String[].class)),json);
  }
  @Bean
  mailuo.workbench.ai.transcription.application.SpeechProofreading speechProofreading(mailuo.workbench.ai.modelgateway.api.ModelExecution models,mailuo.workbench.ai.transcription.adapter.out.LocalSpeechTextModel local){
    return local.configured()?new mailuo.workbench.ai.transcription.application.SpeechProofreading(local):new mailuo.workbench.ai.transcription.application.SpeechProofreading(models);
  }
  @Bean(destroyMethod = "close")
  LocalSpeechEngines speechProcessing(@Value("${mailuo.speech.command:[]}") String command,
      @Value("${mailuo.speech.tts-command:[]}") String ttsCommand,@Value("${mailuo.speech.same-machine-client:false}")boolean sameMachineClient, JsonMapper json,mailuo.workbench.ai.transcription.application.SpeechVoices voices,
      @Value("${mailuo.speech.diagnostics-root:data/speech-diagnostics}")String diagnostics) {
    return new LocalSpeechEngines(List.of(json.readValue(command, String[].class)), List.of(json.readValue(ttsCommand, String[].class)), json,sameMachineClient,voices::current,java.nio.file.Path.of(diagnostics));
  }
}
