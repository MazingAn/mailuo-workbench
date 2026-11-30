package mailuo.workbench.business.invoices.port.out;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import mailuo.workbench.business.invoices.api.FinanceLedger.*;

public interface FinanceStore {
  record BookedFlow(String id, Registration entry, String employeeId, Instant createdAt,String importBatchId,Integer importRowNumber) {
    public BookedFlow(String id,Registration entry,String employeeId,Instant createdAt) {
      this(id,entry,employeeId,createdAt,null,null);
    }
  }
  /** Position grows by absolute movement. The net balance may revisit an earlier amount. */
  record Balance(BigDecimal position, BigDecimal net) {
    public static final Balance EMPTY = new Balance(BigDecimal.ZERO.setScale(2),BigDecimal.ZERO.setScale(2));
  }
  enum Side { FLOW, INVOICE }

  Optional<BookedFlow> flow(String id);
  boolean insertFlow(BookedFlow flow);
  List<BookedFlow> flows(String organizationId, int offset, int limit);
  Optional<Allocation> allocation(String flowId, String requestId);
  List<Allocation> history(Side side, String id);
  boolean reversed(String flowId, String allocationId);
  Balance balance(Side side, String id);
  default BigDecimal allocated(Side side, String id) { return balance(side,id).net(); }
  boolean append(Allocation allocation, Balance previousFlow, Balance previousInvoice);
}
