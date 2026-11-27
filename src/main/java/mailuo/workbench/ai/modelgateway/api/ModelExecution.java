package mailuo.workbench.ai.modelgateway.api;

import java.util.Optional;
import mailuo.workbench.platform.identity.api.Actor;
import tools.jackson.databind.JsonNode;

/** 领域使用的模型契约；配置、授权及供应商传输由网关拥有。 */
public interface ModelExecution {
  record DefaultModel(String id, String name) {}
  record DesktopModel(String routeId, long version, String model, String endpoint, String apiKey, JsonNode options) {
    @Override public String toString() { return "DesktopModel[routeId=" + routeId + ", model=" + model + "]"; }
  }
  DefaultModel defaultModel(Actor actor);
  DesktopModel desktopModel(Actor actor, boolean extraction);
  Optional<DefaultModel> documentVisionModel(Actor actor);
  String extract(Actor actor, DefaultModel model, String system, String input);
  String transcribeDocumentPage(Actor actor, DefaultModel model, String system, String input, byte[] jpeg);
}
