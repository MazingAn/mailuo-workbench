package mailuo.workbench.business.contracts.port.out;

import java.util.Optional;
import java.util.stream.Stream;
import mailuo.workbench.business.contracts.api.ContractFile.State;

public interface SignedContractRegister {
  /** Stable ID order. Excludes removed registrations and returns only identifiers, dates and authorization metadata. */
  Stream<State> registeredDates(String customerId);
  /** All active registrations, in stable ID order, projected to pricing and authorization columns. */
  Stream<State> registeredPrices();
  /** Same metadata and the material amount/currency, limited to one current registration. */
  Optional<State> registeredPrice(String id);
}
