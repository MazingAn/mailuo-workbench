package mailuo.workbench.ai.transcription.application;

import static org.junit.jupiter.api.Assertions.*;
import java.time.*;
import org.junit.jupiter.api.Test;
import mailuo.workbench.ai.transcription.domain.VoiceConfiguration;
import mailuo.workbench.ai.transcription.port.out.VoiceConfigurationStore;
import mailuo.workbench.platform.identity.api.*;

class SpeechVoicesTests {
  static final class Store implements VoiceConfigurationStore {
    VoiceConfiguration value = new VoiceConfiguration("vivian", 1);
    String actor;
    public VoiceConfiguration read() { return value; }
    public VoiceConfiguration save(String speaker, long version, String actor, Instant at) {
      if (version != value.version()) throw new IllegalStateException("stale");
      this.actor = actor; return value = new VoiceConfiguration(speaker, version + 1);
    }
  }
  @Test void companyHasOneVoiceAndOnlyAuthorizedAdministratorMayChangeIt() {
    var store = new Store();
    ResourceAccess access = new ResourceAccess() {
      public boolean permits(Actor actor, String action, String organization, String person) { return actor.employeeId().equals("admin") && action.equals("models.manage"); }
      public void require(Actor actor, String action, String organization, String person) { if (!permits(actor, action, organization, person)) throw new AccessDenied(); }
    };
    var service = new SpeechVoices(store, access, Clock.systemUTC());
    assertEquals("qwen3-vivian-workplace-v1", service.current().id());
    assertThrows(AccessDenied.class, () -> service.select(new Actor("employee"), new SpeechVoices.Selection("serena", 1)));
    assertEquals(1, store.read().version());
    var result = service.select(new Actor("admin"), new SpeechVoices.Selection("uncle_fu", 1));
    assertEquals("uncle_fu", result.speaker()); assertEquals("qwen3-uncle_fu-workplace-v2", result.id());
    assertEquals("admin", store.actor); assertEquals(result, service.current());
    assertThrows(IllegalStateException.class, () -> service.select(new Actor("admin"), new SpeechVoices.Selection("vivian", 1)));
    assertThrows(IllegalArgumentException.class, () -> service.select(new Actor("admin"), new SpeechVoices.Selection("invented", 2)));
    assertEquals("uncle_fu", service.current().speaker());
    var beforePreview=service.current();
    var preview=service.preview(new Actor("admin"),"serena");
    assertEquals("qwen3-serena-preview-v1",preview.id());
    assertEquals(beforePreview,service.current(),"试听不能改变公司配置或版本");
    assertThrows(AccessDenied.class,()->service.preview(new Actor("employee"),"serena"));
    assertThrows(IllegalArgumentException.class,()->service.preview(new Actor("admin"),"invented"));
  }
}
