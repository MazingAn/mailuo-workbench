package mailuo.workbench.business.contracts.api;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Currency;
import java.util.Locale;
import mailuo.workbench.platform.evidence.api.OriginalBlob;

public final class ContractFile {
  private ContractFile() {}
  public interface StrictInput {
    @JsonAnySetter default void unknown(String field, Object ignored) {
      throw new IllegalArgumentException("包含合同业务不支持的字段");
    }
  }
  public record Fields(long revision, BigDecimal amount, String currency, String amountSource, String technicalExcerpt,
                       String technicalSource, String signedOn) implements StrictInput {
    public Fields(long revision, BigDecimal amount, String currency, String amountSource,
        String technicalExcerpt, String technicalSource) {
      this(revision, amount, currency, amountSource, technicalExcerpt, technicalSource, null);
    }
    public Fields {
      if (revision < 0 || amount == null || amount.signum() < 0 || amount.scale() > 4
          || amount.precision() > 24 || amount.scale() < -18) throw new IllegalArgumentException("请核对金额与版本");
      currency = Currency.getInstance(text(currency, 3).toUpperCase(Locale.ROOT)).getCurrencyCode();
      amountSource = text(amountSource, 240);
      technicalExcerpt = text(technicalExcerpt, 12000);
      technicalSource = text(technicalSource, 240);
      if (signedOn != null && !signedOn.isEmpty()) {
        if (!signedOn.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}") || signedOn.startsWith("0000"))
          throw new IllegalArgumentException("签署日期须为有效的年、月、日");
        try {
          LocalDate.parse(signedOn);
        } catch (DateTimeParseException e) {
          throw new IllegalArgumentException("签署日期须为有效的年、月、日", e);
        }
      }
    }
  }
  public static String text(String value, int maximum) {
    if (value == null || value.isBlank() || value.length() > maximum || value.indexOf('\0') >= 0)
      throw new IllegalArgumentException("请核对必填内容及长度");
    return value.strip();
  }
  public record Submission(String contractId, long revision, boolean confirmed) implements StrictInput {}
  public record Decision(long revision, boolean approve, boolean confirmed, String reason) implements StrictInput {}
  public record Item(String id, String number, String title, String customerId, long revision, String status,
                     boolean canEdit, boolean canReview, boolean canOpenOriginal, boolean canFinance, boolean canTechnical,
                     String signedOn, ContractLifecycle.Status fulfillmentStatus, boolean canMaintainFulfillment,
                     boolean canViewDraft, boolean canDelete) {
    public Item(String id, String number, String title, String customerId, long revision, String status,
        boolean canEdit, boolean canReview, boolean canOpenOriginal, boolean canFinance, boolean canTechnical, String signedOn) {
      this(id, number, title, customerId, revision, status, canEdit, canReview, canOpenOriginal, canFinance, canTechnical,
          signedOn, ContractLifecycle.Status.UNRECORDED, false, canEdit || canReview, false);
    }
  }
  public record Draft(Item contract, String amount, String currency, String amountSource, String technicalExcerpt, String technicalSource,
                      String filename, String submittedBy, String reason, ContractIntake.Details intake) {}
  public record Finance(String contractId, long revision, String amount, String currency, String amountSource) {}
  public record Technical(String contractId, long revision, String technicalExcerpt, String technicalSource) {}
  public record Material(long revision, String amount, String currency, String amountSource, String technicalExcerpt, String technicalSource,
                         String filename, OriginalBlob original, String signedOn, ContractIntake.Details intake) {
    public Material(long revision, String amount, String currency, String amountSource, String technicalExcerpt,
        String technicalSource, String filename, OriginalBlob original, String signedOn) {
      this(revision, amount, currency, amountSource, technicalExcerpt, technicalSource, filename, original, signedOn, null);
    }
  }
  public record State(ContractRecord record, String organizationId, Material draft, String submittedBy,
                      String approvalId, Material published, ContractLifecycle.Snapshot lifecycle) {
    public State(ContractRecord record, String organizationId, Material draft, String submittedBy,
        String approvalId, Material published) {
      this(record, organizationId, draft, submittedBy, approvalId, published,
          ContractLifecycle.Snapshot.unrecorded(draft.signedOn()));
    }
  }
}
