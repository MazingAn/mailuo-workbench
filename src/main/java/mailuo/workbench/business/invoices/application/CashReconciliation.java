package mailuo.workbench.business.invoices.application;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.*;
import mailuo.workbench.business.invoices.api.FinanceLedger;
import mailuo.workbench.business.invoices.api.FinanceLedger.*;
import mailuo.workbench.business.invoices.api.InvoiceFile;
import mailuo.workbench.business.invoices.port.out.*;
import mailuo.workbench.business.invoices.port.out.FinanceStore.*;
import mailuo.workbench.platform.identity.api.*;

public final class CashReconciliation {
  public static final String PERMISSION = "finance.reconcile";
  private final FinanceStore ledger;
  private final InvoiceStore invoices;
  private final InvoiceSources sources;
  private final ResourceAccess access;
  private final Clock clock;

  public CashReconciliation(FinanceStore ledger, InvoiceStore invoices, InvoiceSources sources, ResourceAccess access, Clock clock) {
    this.ledger = ledger;
    this.invoices = invoices;
    this.sources = sources;
    this.access = access;
    this.clock = clock;
  }
  public Context context(Actor actor) {
    return new Context(sources.departments().stream().filter(org -> access.permits(actor,PERMISSION,org.id(),null))
        .map(org -> new Organization(org.id(),org.name())).toList());
  }
  void requireOrganization(Actor actor, String org) {
    FinanceLedger.requiredId(org);
    access.require(actor,PERMISSION,org,null);
    if (sources.departments().stream().noneMatch(item -> item.id().equals(org))) throw new Missing();
  }
  private BookedFlow readableFlow(Actor actor, String id) {
    return ledger.flow(FinanceLedger.requiredId(id))
        .filter(item -> access.permits(actor,PERMISSION,item.entry().organizationId(),null)).orElseThrow(Missing::new);
  }
  private InvoiceFile.Entry readableInvoice(Actor actor, String id) {
    return invoices.find(FinanceLedger.requiredId(id)).map(InvoiceStore.Stored::invoice)
        .filter(item -> item.status() == InvoiceFile.Status.RECORDED && access.permits(actor,PERMISSION,item.organizationId(),null))
        .orElseThrow(Missing::new);
  }
  private static void checkPage(int offset, int limit) {
    if (offset < 0 || offset > 1_000_000 || limit < 1 || limit > 100) throw new IllegalArgumentException("查询分页范围无效");
  }
  private static <T> Page<T> page(List<T> values, int offset, int limit) {
    var items = values.stream().limit(limit).toList();
    return new Page<>(items,offset + items.size(),values.size() > limit);
  }
  public FlowDetail register(Actor actor, String id, Registration entry) {
    FinanceLedger.requiredId(id);
    if (entry == null) throw new IllegalArgumentException("请填写资金流水");
    requireOrganization(actor,entry.organizationId());
    checkBookingDate(entry);
    var row = new BookedFlow(id,entry,actor.employeeId(),clock.instant());
    if (!ledger.insertFlow(row)) {
      var existing = ledger.flow(id).orElseThrow(() -> new IllegalStateException("本部门已有该流水号，请打开原流水"));
      if (!existing.entry().organizationId().equals(entry.organizationId())) throw new Missing();
      if (!existing.entry().equals(entry) || !existing.employeeId().equals(actor.employeeId()))
        throw new IllegalStateException("流水标识已用于其他登记，请刷新");
      row = existing;
    }
    return flowDetail(row);
  }
  void checkBookingDate(Registration entry) {
    if (LocalDate.parse(entry.bookedOn()).isAfter(LocalDate.now(clock))) throw new IllegalArgumentException("实际收付款日期不能晚于今天");
  }
  private static Flow flow(BookedFlow row, BigDecimal used) {
    Registration in = row.entry();
    return new Flow(row.id(),in.organizationId(),in.direction(),in.bookedOn(),in.reference(),in.counterparty(),in.currency(),
        in.amount(),used.toPlainString(),new BigDecimal(in.amount()).subtract(used).toPlainString(),in.notes(),row.employeeId(),row.createdAt());
  }
  private static BigDecimal total(List<Allocation> items) {
    return items.stream().map(Allocation::netAmount).reduce(BigDecimal.ZERO.setScale(2),BigDecimal::add);
  }
  private FlowDetail flowDetail(BookedFlow row) {
    var items = ledger.history(Side.FLOW,row.id());
    return new FlowDetail(flow(row,total(items)),items);
  }
  public FlowDetail flowDetail(Actor actor, String id) { return flowDetail(readableFlow(actor,id)); }
  public Page<Flow> flows(Actor actor, String org, int offset, int limit) {
    requireOrganization(actor,org);
    checkPage(offset,limit);
    var rows = ledger.flows(org,offset,limit+1).stream().map(row -> flow(row,ledger.allocated(Side.FLOW,row.id()))).toList();
    return page(rows,offset,limit);
  }
  private static String counterparty(InvoiceFile.Data data) {
    return data.direction() == InvoiceFile.Direction.SALES ? data.buyer() : data.seller();
  }
  private static boolean matches(Registration entry, InvoiceFile.Data data) {
    return entry.direction().matches(data)
        && data.currency().equals(entry.currency()) && FinanceLedger.key(counterparty(data)).equals(FinanceLedger.key(entry.counterparty()));
  }
  private static InvoiceBalance balance(InvoiceFile.Entry row, BigDecimal used) {
    var data = row.data();
    var remaining = new BigDecimal(data.grossAmount()).abs().subtract(used);
    return new InvoiceBalance(row.id(),data.invoiceNumber(),data.direction(),data.credit(),data.issuedOn(),counterparty(data),
        data.currency(),data.grossAmount(),used.toPlainString(),remaining.toPlainString());
  }
  public InvoiceDetail invoiceDetail(Actor actor, String id) {
    var row = readableInvoice(actor,id);
    var items = ledger.history(Side.INVOICE,id);
    return new InvoiceDetail(balance(row,total(items)),items);
  }
  public Page<InvoiceBalance> invoices(Actor actor, String org, String flowId, String q, int offset, int limit) {
    requireOrganization(actor,org);
    checkPage(offset,limit);
    q = InvoiceFile.text(q,200);
    BookedFlow flow = flowId == null ? null : readableFlow(actor,flowId);
    if (flow != null && !org.equals(flow.entry().organizationId())) throw new Missing();
    var scope = new InvoiceStore.Scopes(Set.of(org),Set.of(),actor.employeeId());
    var filter = new InvoiceStore.Filter(q,null,null,null,InvoiceFile.Status.RECORDED);
    var items = new ArrayList<InvoiceBalance>();
    if (flow == null && q == null) {
      for (var item : invoices.page(scope,filter,offset,limit+1))
        items.add(balance(item.invoice(),ledger.allocated(Side.INVOICE,item.invoice().id())));
      return page(items,offset,limit);
    }
    if (flow != null && ledger.allocated(Side.FLOW,flow.id()).compareTo(new BigDecimal(flow.entry().amount())) >= 0) return page(items,offset,limit);
    String term = q == null ? null : q.toLowerCase(Locale.ROOT);
    int matched = 0;
    for (int cursor = 0; ; cursor += 100) {
      var rows = invoices.page(scope,filter,cursor,100);
      for (var item : rows) {
        var invoice = item.invoice();
        if (term != null && !invoice.data().invoiceNumber().toLowerCase(Locale.ROOT).contains(term)
            && !counterparty(invoice.data()).toLowerCase(Locale.ROOT).contains(term)) continue;
        if (flow != null && !matches(flow.entry(),invoice.data())) continue;
        var used = ledger.allocated(Side.INVOICE,invoice.id());
        if (flow != null && used.compareTo(new BigDecimal(invoice.data().grossAmount()).abs()) >= 0) continue;
        if (matched++ >= offset) items.add(balance(invoice,used));
        if (items.size() > limit) return page(items,offset,limit);
      }
      if (rows.size() < 100) return page(items,offset,limit);
    }
  }
  public FlowDetail allocate(Actor actor, String flowId, String requestId, Allocate input) {
    FinanceLedger.requiredId(requestId);
    if (input == null) throw new IllegalArgumentException("请填写核销明细");
    var flow = readableFlow(actor,flowId);
    var invoice = readableInvoice(actor,input.invoiceId());
    if (!flow.entry().organizationId().equals(invoice.organizationId())) throw new Missing();
    if (!matches(flow.entry(),invoice.data())) throw new IllegalArgumentException("请核对购销及退款方向、普通票或红字票、交易对方和币种");
    var posting = new Allocation(requestId,flowId,flow.entry().reference(),invoice.id(),invoice.data().invoiceNumber(),
        input.amount(),actor.employeeId(),clock.instant());
    return post(actor,flow,invoice,posting);
  }
  public FlowDetail reverse(Actor actor,String flowId,String allocationId,String requestId,Reverse input) {
    FinanceLedger.requiredId(allocationId);
    FinanceLedger.requiredId(requestId);
    if (input == null) throw new IllegalArgumentException("请填写冲正原因");
    var flow = readableFlow(actor,flowId);
    var original = ledger.allocation(flowId,allocationId).orElseThrow(Missing::new);
    if (original.kind() != PostingKind.ALLOCATION) throw new IllegalArgumentException("仅可对原核销回执整笔冲正");
    var invoice = readableInvoice(actor,original.invoiceId());
    if (!flow.entry().organizationId().equals(invoice.organizationId())) throw new Missing();
    var posting = new Allocation(requestId,flowId,original.reference(),original.invoiceId(),original.invoiceNumber(),
        original.amount(),actor.employeeId(),clock.instant(),PostingKind.REVERSAL,original.id(),input.reason());
    return post(actor,flow,invoice,posting);
  }
  private FlowDetail post(Actor actor,BookedFlow flow,InvoiceFile.Entry invoice,Allocation posting) {
    var amount = posting.netAmount();
    for (int attempt = 0; attempt < 8; attempt++) {
      var flowBefore = ledger.balance(Side.FLOW,flow.id());
      var invoiceBefore = ledger.balance(Side.INVOICE,invoice.id());
      // Read the reversal guard before the idempotency key. A concurrent successful replay must still return its receipt.
      boolean reversed = posting.kind() == PostingKind.REVERSAL && ledger.reversed(flow.id(),posting.originalAllocationId());
      var replay = ledger.allocation(flow.id(),posting.id());
      if (replay.isPresent()) {
        var old = replay.get();
        if (old.kind() != posting.kind() || !Objects.equals(old.originalAllocationId(),posting.originalAllocationId())
            || !Objects.equals(old.reason(),posting.reason()) || !old.invoiceId().equals(invoice.id())
            || !old.amount().equals(posting.amount()) || !old.createdBy().equals(actor.employeeId()))
          throw new IllegalStateException("此提交标识已用于其他核销");
        return flowDetail(flow);
      }
      if (reversed) throw new IllegalStateException("该核销回执已整笔冲正");
      var flowNet = flowBefore.net().add(amount);
      var invoiceNet = invoiceBefore.net().add(amount);
      if (flowNet.signum() < 0 || invoiceNet.signum() < 0) throw new IllegalStateException("账本净核销额不足，无法冲正");
      if (flowNet.compareTo(new BigDecimal(flow.entry().amount())) > 0)
        throw new IllegalStateException("核销金额超过该笔资金流水的可用余额");
      if (invoiceNet.compareTo(new BigDecimal(invoice.data().grossAmount()).abs()) > 0)
        throw new IllegalStateException("核销金额超过该张发票的未核销余额");
      if (ledger.append(posting,flowBefore,invoiceBefore)) return flowDetail(flow);
      // A concurrent void owns the zero-balance slot permanently. Re-read the authoritative invoice.
      readableInvoice(actor,invoice.id());
    }
    throw new IllegalStateException("资金核销记录正被更新，请使用同一提交标识重试");
  }
}
