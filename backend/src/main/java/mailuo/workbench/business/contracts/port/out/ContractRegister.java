package mailuo.workbench.business.contracts.port.out;

import java.util.Optional;
import mailuo.workbench.business.contracts.api.ContractFile.Material;
import mailuo.workbench.business.contracts.api.ContractLifecycle.Snapshot;
import mailuo.workbench.business.contracts.api.ContractRecord;

public interface ContractRegister {
  boolean hasContracts(String customerId);
  ContractRecord register(ContractRecord record);
  ContractRecord register(ContractRecord record, String organizationId);
  ContractRecord register(ContractRecord record, String organizationId, Snapshot lifecycle);
  ContractRecord registerIntake(ContractRecord record, String organizationId, Material draft, Snapshot lifecycle);
  Optional<ContractRecord> find(String id);
}
