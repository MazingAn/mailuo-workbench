package mailuo.workbench.business.workforce.port.out;

import java.time.Instant;
import java.util.List;
import mailuo.workbench.business.workforce.api.MarketFollowUp.Input;
import mailuo.workbench.business.workforce.api.MarketFollowUp.Item;

public interface FollowUpStore {
  Item record(String employeeId, Input input, Instant at);
  Item readCommitted(String employeeId, Input input);

  List<Item> history(String employeeId, String customerId, int offset, int limit);

  java.util.Optional<Item> find(String customerId, String id);
  List<Item> customerHistory(String customerId, int offset, int limit);
  boolean hasHistory(String customerId);
}
