package mailuo.workbench.business.contracts.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import mailuo.workbench.business.contracts.api.ContractFile.Material;
import mailuo.workbench.business.contracts.api.ContractFile.State;
import mailuo.workbench.business.contracts.api.ContractLifecycle.Status;

public interface ContractMaterials {
  record SubmittedVersion(String employeeId, String organizationId, String signedOn, boolean hadPublishedMaterial) {}

  Optional<State> state(String id);
  Optional<SubmittedVersion> submittedVersion(String id, long revision);
  List<State> forCustomer(String customerId);
  java.util.stream.Stream<State> named(List<String> terms);
  Set<String> organizations();
  List<State> after(String cursor, int limit, Set<String> organizations, boolean legacy, boolean reviewOnly,
      Status fulfillmentStatus);
  void save(State before, String organizationId, Material next, Material published);
  void delete(State before, String employee, Instant at);
  void freeze(State before, String submitter);
  void archive(State state);
  void link(State before, String approvalId);
}
