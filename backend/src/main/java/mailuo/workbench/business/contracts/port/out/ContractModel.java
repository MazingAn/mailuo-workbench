package mailuo.workbench.business.contracts.port.out;

import mailuo.workbench.platform.identity.api.Actor;
import java.util.Optional;
import tools.jackson.databind.JsonNode;

public interface ContractModel {
  record Route(String id, String name) {}
  record DesktopConnection(String routeId, long version, String model, String endpoint, String apiKey, JsonNode options) {
    @Override public String toString() { return "DesktopConnection[routeId=" + routeId + ", model=" + model + "]"; }
  }

  Route route(Actor actor);
  String complete(Actor actor, Route route, String system, String input);
  default DesktopConnection desktop(Actor actor, boolean extraction) { throw new UnsupportedOperationException(); }
  default Optional<Route> visionRoute(Actor actor) { return Optional.empty(); }
  default String transcribe(Actor actor, Route route, String system, String input, byte[] image) {
    throw new UnsupportedOperationException();
  }
}
