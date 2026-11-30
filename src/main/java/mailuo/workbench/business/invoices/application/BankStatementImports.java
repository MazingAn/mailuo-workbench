package mailuo.workbench.business.invoices.application;

import java.time.Clock;
import java.util.*;
import mailuo.workbench.business.invoices.api.BankStatement.*;
import mailuo.workbench.business.invoices.api.FinanceLedger;
import mailuo.workbench.business.invoices.api.FinanceLedger.*;
import mailuo.workbench.business.invoices.port.out.FinanceStore;
import mailuo.workbench.business.invoices.port.out.FinanceStore.BookedFlow;
import mailuo.workbench.business.invoices.port.out.StatementStore;
import mailuo.workbench.business.invoices.port.out.StatementStore.Batch;
import mailuo.workbench.platform.identity.api.*;

public final class BankStatementImports {
  private final StatementStore statements;
  private final FinanceStore ledger;
  private final CashReconciliation finance;
  private final Clock clock;
  public BankStatementImports(StatementStore statements,FinanceStore ledger,CashReconciliation finance,Clock clock) {
    this.statements = statements;
    this.ledger = ledger;
    this.finance = finance;
    this.clock = clock;
  }
  public Report preview(Actor actor,String batchId,Input input) {
    FinanceLedger.requiredId(batchId);
    if (input == null) throw new IllegalArgumentException("请提交银行流水表格");
    finance.requireOrganization(actor,input.organizationId());
    var batch = new Batch(batchId,input,actor.employeeId(),clock.instant(),false);
    if (!statements.insertBatch(batch)) {
      batch = visible(actor,batchId);
      if (!batch.createdBy().equals(actor.employeeId()) || !batch.input().equals(input))
        throw new IllegalStateException("批次编号已占用，修改后的表格请重新预览");
    }
    return inspect(actor,batch).report();
  }
  private Batch visible(Actor actor,String id) {
    var batch = statements.batch(FinanceLedger.requiredId(id)).orElseThrow(Missing::new);
    try { finance.requireOrganization(actor,batch.input().organizationId()); }
    catch (AccessDenied denied) { throw new Missing(); }
    return batch;
  }
  public Report report(Actor actor,String id) { return inspect(actor,visible(actor,id)).report(); }
  public Report confirm(Actor actor,String id) {
    var batch = visible(actor,id);
    if (!batch.createdBy().equals(actor.employeeId())) throw new AccessDenied();
    var plan = inspect(actor,batch);
    if (!plan.report().canConfirm()) return plan.report();
    statements.markStarted(id,clock.instant());
    for (var row : plan.report().rows()) {
      if (row.status() != Status.NEW) continue;
      var entry = plan.entries().get(row.rowNumber());
      var flow = new BookedFlow(UUID.randomUUID().toString(),entry,actor.employeeId(),clock.instant(),id,row.rowNumber());
      if (!ledger.insertFlow(flow)) {
        String key = FinanceLedger.key(entry.reference());
        var winner = statements.flowsByReference(entry.organizationId(),Set.of(key)).get(key);
        if (winner == null) throw new IllegalStateException("此次写入未确认，请按原批次回查后重试");
        if (!sameEntry(entry,winner.entry())) break;
      }
    }
    return report(actor,id);
  }
  private static boolean sameEntry(Registration a,Registration b) {
    return a.direction() == b.direction() && a.bookedOn().equals(b.bookedOn()) && a.currency().equals(b.currency())
        && a.amount().equals(b.amount()) && FinanceLedger.key(a.counterparty()).equals(FinanceLedger.key(b.counterparty()))
        && Objects.equals(a.notes(),b.notes());
  }
  private record Plan(Report report,Map<Integer,Registration> entries) {}
  private static ResultRow rowResult(Row row,Status status,String message,String flowId,Integer duplicateOf) {
    return new ResultRow(row.rowNumber(),status,message,flowId,duplicateOf,row);
  }
  private Plan inspect(Actor actor,Batch batch) {
    var entries = new HashMap<Integer,Registration>();
    var results = new HashMap<Integer,ResultRow>();
    var groups = new LinkedHashMap<String,List<Row>>();
    String org = batch.input().organizationId();
    for (var row : batch.input().rows()) {
      try {
        Direction direction;
        try { direction = Direction.valueOf(Objects.requireNonNullElse(row.direction(),"")); }
        catch (IllegalArgumentException invalid) { throw new IllegalArgumentException("请选择有效的收付款或退款方向"); }
        var entry = new Registration(org,direction,row.bookedOn(),row.reference(),row.counterparty(),row.currency(),row.amount(),row.notes());
        finance.checkBookingDate(entry);
        entries.put(row.rowNumber(),entry);
        groups.computeIfAbsent(FinanceLedger.key(entry.reference()),ignored -> new ArrayList<>()).add(row);
      } catch (IllegalArgumentException invalid) {
        results.put(row.rowNumber(),rowResult(row,Status.INVALID,invalid.getMessage(),null,null));
      }
    }
    var stored = statements.flowsByReference(org,groups.keySet());
    for (var group : groups.entrySet()) {
      var peers = group.getValue();
      var first = peers.getFirst();
      var entry = entries.get(first.rowNumber());
      var saved = stored.get(group.getKey());
      String flowId = saved == null ? null : saved.id();
      boolean mixed = peers.stream().anyMatch(row -> !sameEntry(entry,entries.get(row.rowNumber())));
      for (var row : peers) {
        int number = row.rowNumber();
        ResultRow result;
        if (mixed) result = rowResult(row,Status.CONFLICT,"表内同一流水号出现不同内容",flowId,null);
        else if (saved != null && !sameEntry(entry,saved.entry()))
          result = rowResult(row,Status.CONFLICT,"已有同号流水，交易内容不同",flowId,null);
        else if (number != first.rowNumber())
          result = rowResult(row,Status.DUPLICATE,"与表内第"+first.rowNumber()+"行相同",flowId,first.rowNumber());
        else if (saved == null) result = rowResult(row,Status.NEW,"待登记",null,null);
        else if (batch.id().equals(saved.importBatchId()) && Objects.equals(number,saved.importRowNumber()))
          result = rowResult(row,Status.IMPORTED,"本批已登记",flowId,null);
        else result = rowResult(row,Status.DUPLICATE,"已有相同资金流水，跳过",flowId,null);
        results.put(number,result);
      }
    }
    var rows = batch.input().rows().stream().map(row -> results.get(row.rowNumber())).toList();
    boolean blocked = rows.stream().anyMatch(row -> row.status() == Status.CONFLICT || row.status() == Status.INVALID);
    State state;
    if (blocked) state = rows.stream().anyMatch(row -> row.status() == Status.IMPORTED) ? State.PARTIAL : State.BLOCKED;
    else if (!batch.started()) state = State.PREVIEW;
    else if (rows.stream().anyMatch(row -> row.status() == Status.NEW)) state = State.PROCESSING;
    else state = State.COMPLETED;
    boolean canConfirm = !blocked && state != State.COMPLETED && batch.createdBy().equals(actor.employeeId());
    return new Plan(new Report(batch.id(),org,batch.input().sourceName(),state,canConfirm,rows),entries);
  }
}
