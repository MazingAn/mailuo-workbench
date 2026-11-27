package mailuo.workbench.platform.audit.port.out;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import mailuo.workbench.platform.audit.api.OperationEvent;

public interface OperationAuditStore {
  void start(
      UUID id,
      String actor,
      String method,
      String action,
      String object,
      String before,
      String request,
      String address);

  java.util.Optional<OperationEvent> byId(UUID id);

  void finish(UUID id, String actor, int result, String after);

  boolean loginLimited(String address, String username);

  List<OperationEvent> search(
      String actor,
      String object,
      String action,
      Instant from,
      Instant until,
      int offset,
      int limit);
}
