package mailuo.workbench.business.contracts.api;

import java.math.BigDecimal;
import java.util.Currency;
import java.util.List;
import java.util.Locale;
import mailuo.workbench.business.contracts.api.ContractFile.StrictInput;

public final class ContractIntake {
  public static final int MAX_LEGACY_JSON_BYTES = 15 * 1024 * 1024;
  public static final int MAX_METADATA_BYTES = 1024 * 1024;

  private ContractIntake() {}

  public record Source(String customerId, String filename, byte[] file) implements StrictInput {}
  public record Registration(String id, String number, String title, String customerId, String filename,
                             byte[] file, Content content, boolean confirmed, ContractLifecycle.Initial lifecycle) implements StrictInput {
    public Registration(String id, String number, String title, String customerId, String filename,
        byte[] file, Content content, boolean confirmed) {
      this(id, number, title, customerId, filename, file, content, confirmed, null);
    }
  }

  /** 日期保留合同原文，可表达「验收后 30 日内」等相对期限。 */
  public record Clause(String text, String due, String source, String plannedOn, String actualOn, String actualSource,
                       Integer extensionMonths, String expectedOn) implements StrictInput {
    public Clause(String text, String due, String source) { this(text, due, source, null, null, null); }
    public Clause(String text, String due, String source, String plannedOn, String actualOn, String actualSource) {
      this(text, due, source, plannedOn, actualOn, actualSource, null, null);
    }

    public Clause {
      text = ContractFile.text(text, 1000);
      due = optional(due, 300);
      source = optional(source, 240);
      plannedOn = ContractLifecycle.date(plannedOn, "计划日期");
      actualOn = ContractLifecycle.date(actualOn, "实际日期");
      actualSource = actualOn == null ? null : optional(actualSource, 240);
      if (extensionMonths != null && !List.of(1, 2, 3, 6, 12).contains(extensionMonths))
        throw new IllegalArgumentException("请选择 1、2、3、6 或 12 个月的延期");
      expectedOn = ContractLifecycle.date(expectedOn, "预计日期");
    }
  }

  public record Content(String summary, String technicalExcerpt, String technicalSource,
                        List<Clause> milestones, String amount, String currency, String amountSource,
                        List<Clause> payments, String deliveryCycle) implements StrictInput {
    public Content {
      summary = optional(summary, 4000);
      technicalExcerpt = optional(technicalExcerpt, 12000);
      technicalSource = optional(technicalSource, 240);
      milestones = clauses(milestones);
      amount = amount(amount);
      currency = optional(currency, 3);
      if (currency != null) currency = Currency.getInstance(currency.toUpperCase(Locale.ROOT)).getCurrencyCode();
      amountSource = optional(amountSource, 240);
      payments = clauses(payments);
      deliveryCycle = optional(deliveryCycle, 4000);
    }

    public boolean hasMaterial() {
      return summary != null || technicalExcerpt != null || technicalSource != null || !milestones.isEmpty()
          || amount != null || currency != null || amountSource != null || !payments.isEmpty() || deliveryCycle != null;
    }

    private static String amount(String value) {
      var normalized = optional(value, 40);
      if (normalized == null) return null;
      if (!normalized.matches("[0-9]{1,24}(\\.[0-9]{1,4})?"))
        throw new IllegalArgumentException("合同金额须为非负数字，小数最多四位");
      var amount = new BigDecimal(normalized);
      if (amount.precision() > 24) throw new IllegalArgumentException("合同金额最多 24 位");
      return amount.toPlainString();
    }
  }

  public record Candidate(String number, String title, String signedOn, String signedSource) {
    public Candidate(String number, String title, String signedOn) { this(number, title, signedOn, null); }
  }
  public record FulfillmentSuggestion(ContractLifecycle.Status status, String effectiveOn, String source, String quote) {}
  public record FieldEvidence(String field, String source, String quote) {}
  public record Preview(Content content, List<String> notices, Candidate candidate, FulfillmentSuggestion fulfillment,
                        List<FieldEvidence> evidence, List<String> partyNames) {
    public Preview(Content content, List<String> notices, Candidate candidate) { this(content, notices, candidate, null); }
    public Preview(Content content, List<String> notices, Candidate candidate, FulfillmentSuggestion fulfillment) {
      this(content, notices, candidate, fulfillment, List.of(), List.of());
    }
    public Preview(Content content, List<String> notices, Candidate candidate, FulfillmentSuggestion fulfillment,
                   List<FieldEvidence> evidence) {
      this(content, notices, candidate, fulfillment, evidence, List.of());
    }
    public Preview {
      evidence = evidence == null ? List.of() : List.copyOf(evidence);
      partyNames = partyNames == null ? List.of() : List.copyOf(partyNames);
    }
  }
  public record TextBatch(String firstSource, String lastSource, String text) {}
  public record AgentSource(Preview preview, List<TextBatch> batches) {}
  public record ExtractionProgress(String phase, int totalPages, int recognizedPages, int batch, int totalBatches,
                                     List<Integer> batchPages, List<Integer> failedPages, List<Integer> blankPages,
                                     List<Integer> reviewPages, List<Integer> reviewedPages) {
    public ExtractionProgress(String phase, int totalPages, int recognizedPages, int batch, int totalBatches,
                              List<Integer> batchPages, List<Integer> failedPages) {
      this(phase, totalPages, recognizedPages, batch, totalBatches, batchPages, failedPages, List.of(), List.of(), List.of());
    }
    public ExtractionProgress {
      blankPages = blankPages == null ? List.of() : List.copyOf(blankPages);
      reviewPages = reviewPages == null ? List.of() : List.copyOf(reviewPages);
      reviewedPages = reviewedPages == null ? List.of() : List.copyOf(reviewedPages);
    }
    public ExtractionProgress batch(String nextPhase, int nextBatch, int count, List<Integer> pages) {
      return new ExtractionProgress(nextPhase, totalPages, recognizedPages, nextBatch, count, pages,
          failedPages, blankPages, reviewPages, reviewedPages);
    }
  }
  /** Normalized top-left coordinates in the rendered crop-box frame, including PDF page rotation. */
  public record OcrRegion(String text, double confidence, List<List<List<Double>>> polygons) {}
  public record OcrPage(int page, int width, int height, List<OcrRegion> regions) {}
  public record ExtractionResult(java.util.UUID retryId, ExtractionProgress progress, AgentSource source,
                                 java.util.Map<Integer, OcrPage> ocrPages) {
    public ExtractionResult(java.util.UUID retryId, ExtractionProgress progress, AgentSource source) {
      this(retryId, progress, source, java.util.Map.of());
    }
    public ExtractionResult { ocrPages = ocrPages == null ? java.util.Map.of() : java.util.Map.copyOf(ocrPages); }
  }
  public record ExtractionSource(String customerId, String filename, Boolean includeText, String instruction) implements StrictInput {
    public ExtractionSource {
      includeText = Boolean.TRUE.equals(includeText);
    }

    public ExtractionSource(String customerId, String filename, boolean includeText) { this(customerId, filename, includeText, null); }
  }
  public record RetryPages(List<Integer> pages, boolean includeText, String instruction) implements StrictInput {
    public RetryPages(List<Integer> pages, boolean includeText) { this(pages, includeText, null); }
  }
  public record AgentTurn(String instruction) implements StrictInput {}
  public record HarnessWork(String modelId, String modelName, String system, List<TextBatch> batches, ExtractionProgress progress) {}
  public record HarnessRequest(String modelId, String input) implements StrictInput {}
  public record HarnessReply(int index, String modelId, String modelName, String text, String receipt) implements StrictInput {}
  public record HarnessResult(List<HarnessReply> replies, int attempted) implements StrictInput {}
  public record DirectHarnessReply(int index, String text, String providerModel, String responseId) implements StrictInput {}
  public record DirectHarnessResult(List<DirectHarnessReply> replies, int attempted, long expiresAt, String grant) implements StrictInput {}
  public record DirectBatchReceipt(int index, String providerModel, String responseId) {}
  public record CustomerLink(String id, String name, String organizationId) {}
  public record Parties(List<String> names, CustomerLink customer, boolean confirmed, List<String> partyBNames, String counterpartySide) {
    public Parties(List<String> names, CustomerLink customer, boolean confirmed) {
      this(names, customer, confirmed, List.of(), customer == null ? null : "A");
    }
    public Parties { partyBNames = partyBNames == null ? List.of() : List.copyOf(partyBNames); }
  }
  public record CustomerSelection(String customerId) implements StrictInput {}
  public record AgentResult(Preview preview, String engine, String modelName, java.util.UUID retryId, ExtractionProgress progress,
                            Parties parties, String answer, String referenceOn, List<DirectBatchReceipt> directBatches) {
    public AgentResult(Preview preview, String engine, String modelName, java.util.UUID retryId, ExtractionProgress progress,
        Parties parties, String answer, String referenceOn) {
      this(preview, engine, modelName, retryId, progress, parties, answer, referenceOn, null);
    }
    public AgentResult(Preview preview, String engine, String modelName, java.util.UUID retryId, ExtractionProgress progress) {
      this(preview, engine, modelName, retryId, progress, null, null, null);
    }
    public AgentResult(Preview preview, String engine, String modelName, java.util.UUID retryId, ExtractionProgress progress, Parties parties) {
      this(preview, engine, modelName, retryId, progress, parties, null, null);
    }
    public AgentResult(Preview preview, String engine, String modelName, java.util.UUID retryId, ExtractionProgress progress,
        Parties parties, String answer) {
      this(preview, engine, modelName, retryId, progress, parties, answer, null);
    }
  }
  public record FollowUpQuestion(String question) implements StrictInput {}
  public record FollowUpAnswer(String text, String modelName) {}
  public record FollowUpMessage(String question, String answer, String recordedAt) {}
  public record Schedule(String signedOn, List<Clause> milestones, List<Clause> payments) implements StrictInput {}
  public record SessionTurn(String instruction, AgentResult result, String recordedAt) {}
  public record Session(String id, String customerId, List<SessionTurn> turns) {}
  public record Details(String summary, List<Clause> milestones, List<Clause> payments,
                        String deliveryCycle, String recordedBy, String partyA, String partyB, String ourSide) {
    public Details(String summary, List<Clause> milestones, List<Clause> payments, String deliveryCycle, String recordedBy) {
      this(summary, milestones, payments, deliveryCycle, recordedBy, null, null, null);
    }
  }

  private static String optional(String value, int max) {
    return value == null || value.isBlank() ? null : ContractFile.text(value.strip(), max);
  }

  private static List<Clause> clauses(List<Clause> clauses) {
    if (clauses == null) return List.of();
    if (clauses.stream().anyMatch(java.util.Objects::isNull))
      throw new IllegalArgumentException("合同条款不能为空");
    return List.copyOf(clauses);
  }
}
