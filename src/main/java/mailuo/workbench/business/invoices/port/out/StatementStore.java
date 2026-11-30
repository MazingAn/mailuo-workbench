package mailuo.workbench.business.invoices.port.out;

import java.time.Instant;
import java.util.*;
import mailuo.workbench.business.invoices.api.BankStatement.Input;

public interface StatementStore {
  record Batch(String id,Input input,String createdBy,Instant createdAt,boolean started) {}
  Optional<Batch> batch(String id);
  boolean insertBatch(Batch batch);
  void markStarted(String id,Instant at);
  Map<String,FinanceStore.BookedFlow> flowsByReference(String organizationId,Set<String> referenceKeys);
}
