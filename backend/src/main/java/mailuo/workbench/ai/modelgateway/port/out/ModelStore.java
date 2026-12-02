package mailuo.workbench.ai.modelgateway.port.out;

import java.util.*;
import mailuo.workbench.ai.modelgateway.api.ModelAccounting.*;
import mailuo.workbench.ai.modelgateway.domain.ModelRoute;

public interface ModelStore {
  record Allowance(String personId, String routeId, long dailyLimit, boolean enabled) {}

  List<ModelRoute> routes();

  void save(ModelRoute route);
  default Optional<String> defaultRoute() { return Optional.empty(); }
  default void selectDefault(String routeId) { throw new UnsupportedOperationException(); }

  record DailyQuota(String routeId, String name, long limit, long charged, long held) {
    public long remaining() { return Math.max(0L, limit - charged - held); }
  }
  default List<DailyQuota> personalQuotas(String personId) { throw new UnsupportedOperationException(); }

  List<Allowance> allowances(String personId);

  void allow(Allowance allowance);

  UUID reserve(String personId, ModelRoute route, long tokens, boolean administrator);
  default UUID reserve(String personId, ModelRoute route, long tokens, boolean administrator, PersonalWork work) {
    return reserve(personId,route,tokens,administrator);
  }
  default Reservation reserveDirect(String personId,String scope,DirectRequest request,ModelRoute route,long tokens,
      boolean administrator,boolean priced) { throw new UnsupportedOperationException(); }
  default Optional<Reservation> priorDirect(String personId,String scope,DirectRequest request) { return Optional.empty(); }
  default void receipt(String personId,String scope,UUID call,Receipt receipt) { throw new UnsupportedOperationException(); }
  default List<Row> companyUsage(Range range) { throw new UnsupportedOperationException(); }

  default UUID reserveMeeting(String personId, ModelRoute route, long tokens,
      mailuo.workbench.ai.modelgateway.api.MeetingInference.Operation operation) {
    throw new UnsupportedOperationException();
  }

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
