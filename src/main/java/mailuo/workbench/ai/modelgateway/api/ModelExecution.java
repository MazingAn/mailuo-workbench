package mailuo.workbench.ai.modelgateway.api;

import java.util.Optional;
import mailuo.workbench.platform.identity.api.Actor;
import tools.jackson.databind.JsonNode;

/** 领域使用的模型契约；配置、授权及供应商传输由网关拥有。 */
public interface ModelExecution {
  enum Block { NO_DEFAULT, NOT_AUTHORIZED, DAILY_QUOTA }
  final class Blocked extends IllegalStateException {
    private final Block reason;
    public Blocked(Block reason,String message) { super(message); this.reason=reason; }
    public Block reason() { return reason; }
  }
  record DefaultModel(String id, String name) {}
  record DesktopModel(String routeId, long version, String model, String endpoint, String apiKey, JsonNode options) {
    @Override public String toString() { return "DesktopModel[routeId=" + routeId + ", model=" + model + "]"; }
  }
  DefaultModel defaultModel(Actor actor);
  DesktopModel desktopModel(Actor actor, boolean extraction);
  Optional<DefaultModel> documentVisionModel(Actor actor);
  String extract(Actor actor, DefaultModel model, String system, String input);
  default String extract(Actor actor, DefaultModel model, String system, String input, ModelAccounting.PersonalWork work) {
    return extract(actor,model,system,input);
  }
  String transcribeDocumentPage(Actor actor, DefaultModel model, String system, String input, byte[] jpeg);
}
