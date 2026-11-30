package mailuo.workbench.business.contracts.port.out;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import mailuo.workbench.business.contracts.api.ContractRecord;
import mailuo.workbench.platform.evidence.api.OriginalBlob;
import tools.jackson.databind.JsonNode;

public interface ContractIntakeDraftStore {
  record Draft(UUID id, String filename, long version, OriginalBlob original, JsonNode fields, ContractRecord registered) {}
  record Summary(UUID id, String filename, String title, boolean registered, java.time.Instant updatedAt) {
    public Summary(UUID id, String filename, String title, boolean registered) { this(id, filename, title, registered, null); }
  }

  void insert(String owner, Draft draft);
  Optional<Draft> find(String owner, UUID id);
  List<Summary> recent(String owner, boolean includeRegistered, int offset);
  boolean save(String owner, UUID id, long expected, JsonNode fields);
  void finish(String owner, UUID id, ContractRecord record);
  default boolean attachOriginal(String owner, UUID id, long version, String filename, OriginalBlob original) {
    throw new UnsupportedOperationException();
  }
}
