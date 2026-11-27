package mailuo.workbench.ai.transcription.application;

import java.time.Clock;
import java.util.List;
import mailuo.workbench.ai.transcription.api.SpeechVoice;
import mailuo.workbench.ai.transcription.domain.VoiceConfiguration;
import mailuo.workbench.ai.transcription.port.out.VoiceConfigurationStore;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.ResourceAccess;

public final class SpeechVoices {
  public static final String PREVIEW_TEXT="您好，这里是脉络工作台。请核对项目进度和合同安排，我们会及时跟进，确保每一项工作都有明确结果。";
  public record Settings(SpeechVoice current, List<VoiceConfiguration.Option> options,String previewText) {}
  public record Selection(String speaker, long version) {}
  private final VoiceConfigurationStore store;
  private final ResourceAccess access;
  private final Clock clock;
  public SpeechVoices(VoiceConfigurationStore store, ResourceAccess access, Clock clock) { this.store = store; this.access = access; this.clock = clock; }
  private SpeechVoice view(VoiceConfiguration value) { return new SpeechVoice(value.profileId(), value.speaker(), value.label(), VoiceConfiguration.INSTRUCTION, value.version()); }
  public SpeechVoice current() { return view(store.read()); }
  public void requirePreview(Actor actor){access.require(actor,"models.manage",null,null);}
  public Settings settings(Actor actor) { requirePreview(actor); return new Settings(current(), VoiceConfiguration.OPTIONS,PREVIEW_TEXT); }
  public SpeechVoice preview(Actor actor,String speaker) {
    requirePreview(actor);
    var value=new VoiceConfiguration(speaker,1);
    return new SpeechVoice("qwen3-"+speaker+"-preview-v1",speaker,value.label(),VoiceConfiguration.INSTRUCTION,1);
  }
  public SpeechVoice select(Actor actor, Selection input) {
    access.require(actor, "models.manage", null, null);
    if (input == null) throw new IllegalArgumentException("请选择公司统一音色");
    new VoiceConfiguration(input.speaker(), input.version());
    return view(store.save(input.speaker(), input.version(), actor.employeeId(), clock.instant()));
  }
}
