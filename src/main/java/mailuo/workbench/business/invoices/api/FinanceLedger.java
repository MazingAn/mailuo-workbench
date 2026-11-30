package mailuo.workbench.business.invoices.api;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Locale;

public final class FinanceLedger {
  private FinanceLedger() {}
  public enum Direction {
    RECEIPT(InvoiceFile.Direction.SALES,false), PAYMENT(InvoiceFile.Direction.PURCHASE,false),
    CUSTOMER_REFUND(InvoiceFile.Direction.SALES,true), SUPPLIER_REFUND(InvoiceFile.Direction.PURCHASE,true);
    private final InvoiceFile.Direction invoices;
    private final boolean credit;
    Direction(InvoiceFile.Direction invoices, boolean credit) { this.invoices = invoices; this.credit = credit; }
    public boolean matches(InvoiceFile.Data data) { return invoices == data.direction() && credit == data.credit(); }
  }
  public static final class Missing extends RuntimeException {}

  public record Organization(String id, String name) {}
  public record Context(List<Organization> organizations) {}
  public record Page<T>(List<T> items, int nextOffset, boolean hasMore) {}
  public record Registration(String organizationId, Direction direction, String bookedOn, String reference,
      String counterparty, String currency, String amount, String notes) {
    public Registration {
      organizationId = requiredId(organizationId);
      if (direction == null) throw new IllegalArgumentException("请选择收款或付款");
      try { bookedOn = LocalDate.parse(required(bookedOn,10)).toString(); }
      catch (DateTimeParseException e) { throw new IllegalArgumentException("请输入有效的到账或扣款日期"); }
      reference = required(reference,128);
      counterparty = required(counterparty,200);
      currency = required(currency,3).toUpperCase(Locale.ROOT);
      if (!currency.matches("[A-Z]{3}")) throw new IllegalArgumentException("币种须为三位代码");
      amount = positive(amount);
      notes = InvoiceFile.text(notes,1000);
    }
  }
  public record Flow(String id, String organizationId, Direction direction, String bookedOn, String reference,
      String counterparty, String currency, String amount, String allocatedAmount, String remainingAmount,
      String notes, String createdBy, Instant createdAt) {}
  public record InvoiceBalance(String id, String invoiceNumber, InvoiceFile.Direction direction, boolean credit,
      String issuedOn, String counterparty, String currency, String grossAmount, String allocatedAmount, String remainingAmount) {}
  public record Allocate(String invoiceId, String amount) {
    public Allocate { invoiceId = requiredId(invoiceId); amount = positive(amount); }
  }
  public enum PostingKind { ALLOCATION, REVERSAL }
  public record Reverse(String reason) {
    public Reverse {
      reason = InvoiceFile.text(reason,500);
      if (reason == null) throw new IllegalArgumentException("请填写冲正原因，最多500字");
    }
    @com.fasterxml.jackson.annotation.JsonAnySetter
    public void rejectExtraField(String field,Object value) {
      throw new IllegalArgumentException("冲正按原回执整笔办理，只可填写冲正原因");
    }
  }
  public record Allocation(String id, String flowId, String reference, String invoiceId, String invoiceNumber,
      String amount, String createdBy, Instant createdAt, PostingKind kind, String originalAllocationId, String reason) {
    public Allocation {
      if (kind == null) kind = PostingKind.ALLOCATION; // Existing receipts predate typed ledger entries.
    }
    public Allocation(String id,String flowId,String reference,String invoiceId,String invoiceNumber,
        String amount,String createdBy,Instant createdAt) {
      this(id,flowId,reference,invoiceId,invoiceNumber,amount,createdBy,createdAt,PostingKind.ALLOCATION,null,null);
    }
    public BigDecimal netAmount() {
      var value = new BigDecimal(amount);
      return kind == PostingKind.REVERSAL ? value.negate() : value;
    }
  }
  public record FlowDetail(Flow flow, List<Allocation> allocations) {}
  public record InvoiceDetail(InvoiceBalance invoice, List<Allocation> allocations) {}

  public static String requiredId(String value) {
    String id = InvoiceFile.id(value);
    if (id == null || !id.equals(value)) throw new IllegalArgumentException("请提供有效的资料标识");
    return id;
  }
  private static String required(String value, int max) {
    String text = InvoiceFile.text(value,max);
    if (text == null || text.chars().anyMatch(Character::isISOControl))
      throw new IllegalArgumentException("请完整填写流水日期、流水号、交易对方和币种");
    return text;
  }
  public static String key(String value) {
    return Normalizer.normalize(value,Normalizer.Form.NFKC).strip().toUpperCase(Locale.ROOT);
  }
  private static String positive(String input) {
    if (input == null || !input.matches("[0-9]{1,14}(\\.[0-9]{1,2})?"))
      throw new IllegalArgumentException("金额须为正数，最多14位整数和两位小数");
    var amount = new BigDecimal(input);
    if (amount.signum() <= 0) throw new IllegalArgumentException("金额必须大于零");
    return amount.setScale(2).toPlainString();
  }
}
