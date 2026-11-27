package mailuo.workbench.business.contracts.port.out;

import mailuo.workbench.business.contracts.api.ContractLifecycle.Snapshot;

public interface ContractLifecycleStore {
  boolean saveLifecycle(String contractId, long previousVersion, Snapshot next);
}
