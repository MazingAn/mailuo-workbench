package mailuo.workbench.ai.modelgateway.port.out;

import java.util.*;
import mailuo.workbench.ai.modelgateway.domain.ModelRoute;

public interface ModelStore {
  record Allowance(String personId, String routeId, long dailyLimit, boolean enabled) {}

  List<ModelRoute> routes();

  void save(ModelRoute route);
  default Optional<String> defaultRoute() { return Optional.empty(); }
  default void selectDefault(String routeId) { throw new UnsupportedOperationException(); }

  List<Allowance> allowances(String personId);

  void allow(Allowance allowance);

  UUID reserve(String personId, ModelRoute route, long tokens, boolean administrator);

  void finish(
      UUID call,
      long input,
      long output,
      boolean reported,
      String state,
      String error,
      ModelRoute route);

  default void finish(UUID call, long input, long output, boolean reported, String state, String error,
                      ModelRoute route, boolean hasPrice) {
    finish(call, input, output, reported, state, error, route);
  }

  List<Map<String, Object>> usage(String personId, int days);
}
