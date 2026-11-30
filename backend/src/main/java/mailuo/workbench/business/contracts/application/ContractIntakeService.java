package mailuo.workbench.business.contracts.application;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PushbackInputStream;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import mailuo.workbench.business.contracts.api.ContractFile;
import mailuo.workbench.business.contracts.api.ContractIntake.*;
import mailuo.workbench.business.contracts.api.ContractRecord;
import mailuo.workbench.business.contracts.api.ContractLifecycle;
import mailuo.workbench.business.contracts.port.out.ContractRegister;
import mailuo.workbench.business.contracts.port.out.ContractIntakeDraftStore;
import mailuo.workbench.platform.evidence.api.OriginalFiles;
import mailuo.workbench.platform.identity.api.Actor;

public final class ContractIntakeService implements AutoCloseable {
  private final ContractManagement management;
  private final ContractRegister register;
  private final OriginalFiles originals;
  private final Clock clock;
  private final mailuo.workbench.business.contracts.port.out.ContractDocumentProcessing documents;

  public ContractIntakeService(ContractManagement management, ContractRegister register, OriginalFiles originals, Clock clock,
      mailuo.workbench.business.contracts.port.out.ContractDocumentProcessing documents) {
    this.management = management;
    this.register = register;
    this.originals = originals;
    this.clock = clock;
    this.documents = java.util.Objects.requireNonNull(documents);
  }

  public Preview preview(Actor actor, Source input) {
    return preview(actor, input, stream(input.file()));
  }

  public Preview preview(Actor actor, Source input, InputStream file) {
    return analyze(actor, input, file, false).preview();
  }

  public AgentSource agentSource(Actor actor, Source input) {
    return agentSource(actor, input, stream(input.file()));
  }

  public AgentSource agentSource(Actor actor, Source input, InputStream file) {
    return analyze(actor, input, file, true);
  }

  private AgentSource analyze(Actor actor, Source input, InputStream file, boolean includeText) {
    management.requireIntake(actor, input.customerId(), true);
    var extension = extension(filename(input.filename()));
    try {
      return documents.analyze(extension, file, includeText);
    } catch (IOException failure) {
      throw new UncheckedIOException("合同原件无法读取", failure);
    }
  }

  public ExtractionResult extractWithProgress(Actor actor, Source input, InputStream file, boolean includeText,
      Consumer<ExtractionProgress> report) throws IOException {
    return extractWithProgress(actor, input, file, includeText, false, report);
  }

  public ExtractionResult extractWithProgress(Actor actor, Source input, InputStream file, boolean includeText, boolean keepSource,
      Consumer<ExtractionProgress> report) throws IOException {
    if (keepSource && (input.customerId() == null || input.customerId().isBlank())) management.requireIntakeDiscovery(actor);
    else management.requireIntake(actor, input.customerId(), true);
    String extension = extension(filename(input.filename()));
    return documents.start(actor, input.customerId(), extension, file, includeText, keepSource, report);
  }

  public void requireIntakeSession(Actor actor, String customer) {
    if (customer == null) management.requireIntakeDiscovery(actor);
    else management.requireIntake(actor, customer, true);
  }

  public void requireWorkingDraft(Actor actor, String customer, boolean material) {
    if (customer != null) { management.requireIntake(actor, customer, material); return; }
    var context = management.context(actor);
    if ((material ? context.materialOrganizations() : context.managedOrganizations()).isEmpty())
      throw new mailuo.workbench.platform.identity.api.AccessDenied();
  }

  public OcrPage pageGeometry(Actor actor, String filename, InputStream file, int page) throws IOException {
    requireIntakeSession(actor, null);
    if (!extension(filename(filename)).equals("pdf")) throw new IllegalArgumentException("只有 PDF 原件支持页内定位");
    return documents.geometry(file, page);
  }

  public CustomerLink linkCustomer(Actor actor, String customerId) { return management.linkCustomer(actor, customerId); }

  public Parties identifyCustomer(Actor actor, String confirmedId, AgentSource source, Preview preview) {
    var names = preview.partyNames().isEmpty() ? ContractPartyNames.extract(source.batches()) : preview.partyNames();
    var partyB = ContractPartyNames.extractPartyB(source.batches());
    if (confirmedId != null) return new Parties(names, linkCustomer(actor, confirmedId), true, partyB, null);
    var left = names.isEmpty() ? null : management.suggestPartyA(actor, names).customer();
    var right = partyB.isEmpty() ? null : management.suggestPartyA(actor, partyB).customer();
    if (left != null && right != null) return new Parties(names, null, false, partyB, null);
    return new Parties(names, left == null ? right : left, false, partyB, left != null ? "A" : right != null ? "B" : null);
  }

  public ExtractionResult retryPages(Actor actor, UUID id, List<Integer> pages, boolean includeText,
      Consumer<ExtractionProgress> report) throws IOException {
    return documents.retry(actor, id, pages, includeText, report);
  }

  public ExtractionResult reviewImages(Actor actor, String customerId, ExtractionResult source, List<Integer> pages,
      Consumer<ExtractionProgress> report) {
    return documents.review(actor, customerId, source, pages, report);
  }

  public ExtractionResult extractionSnapshot(Actor actor, UUID id, ExtractionResult fallback) {
    var latest = documents.snapshot(actor, id);
    return latest == null ? fallback : latest;
  }

  public void discardExtraction(Actor actor, UUID id) throws IOException {
    documents.discard(actor, id);
  }

  @Override public void close() { documents.close(); }

  public ContractRecord record(Actor actor, Registration input) {
    return record(actor, prepare(actor, input, stream(input.file())));
  }

  public record PreparedRegistration(ContractRecord record, ContractFile.Material draft,
                                   ContractLifecycle.Snapshot lifecycle, boolean requiresMaterial) {}

  public PreparedRegistration prepare(Actor actor, Registration input, InputStream file) {
    var record = new ContractRecord(input.id(), input.number(), input.title(), input.customerId(), 1);
    boolean hasFile = file != null || input.filename() != null && !input.filename().isBlank();
    var content = input.content() == null
        ? new Content(null, null, null, null, null, null, null, null, null) : input.content();
    boolean requiresMaterial = hasFile || content.hasMaterial();
    var access = management.requireIntake(actor, record.customerId(), requiresMaterial);
    if (!input.confirmed()) throw new IllegalArgumentException("请确认已核对合同登记信息");
    var name = hasFile ? filename(input.filename()) : null;
    if (hasFile) extension(name);
    var lifecycle = ContractLifecycle.Snapshot.register(input.lifecycle(), actor.employeeId(),
        Instant.ofEpochMilli(clock.millis()), access.canReadMaterial());
    var schedule = ContractTimeline.calculate(new Schedule(lifecycle.signedOn(), content.milestones(), content.payments()));
    var details = new Details(content.summary(), schedule.milestones(), schedule.payments(), content.deliveryCycle(),
        actor.employeeId());
    try {
      var blob = hasFile ? originals.put(nonEmpty(file)) : null;
      var draft = new ContractFile.Material(hasFile ? 1 : 0, content.amount(), content.currency(), content.amountSource(),
          content.technicalExcerpt(), content.technicalSource(), name, blob, lifecycle.signedOn(), details);
      return new PreparedRegistration(record, draft, lifecycle, requiresMaterial);
    } catch (IOException failure) {
      throw new UncheckedIOException("合同原件无法保存", failure);
    }
  }

  public ContractRecord record(Actor actor, PreparedRegistration input) {
    var access = management.requireIntake(actor, input.record().customerId(), input.requiresMaterial());
    return register.registerIntake(input.record(), access.organizationId(), input.draft(), input.lifecycle());
  }

  ContractRecord recordDraft(Actor actor, ContractIntakeDraftStore.Draft draft, ContractIntakeDrafts.Register input) {
    String number = input.noNumber() ? "无编号-" + draft.id() : input.number();
    var contract = new ContractRecord(draft.id().toString(), number, input.title(), input.customerId(), 1);
    boolean includesMaterial = draft.original() != null || input.content() != null && input.content().hasMaterial();
    var access = management.requireIntake(actor, contract.customerId(), includesMaterial);
    var partyA = ContractFile.text(input.partyA(), 200);
    var partyB = ContractFile.text(input.partyB(), 200);
    var side = input.ourSide();
    if (side != null && !side.equals("A") && !side.equals("B")) throw new IllegalArgumentException("请选择我方签约身份");
    var status = input.lifecycle() == null ? new ContractLifecycle.Initial(null, ContractLifecycle.Status.UNRECORDED, null, null)
        : input.lifecycle();
    var lifecycle = ContractLifecycle.Snapshot.register(status, actor.employeeId(), clock.instant(), access.canReadMaterial());
    var content = input.content() == null ? new Content(null, null, null, null, null, null, null, null, null) : input.content();
    var schedule = ContractTimeline.calculate(new Schedule(lifecycle.signedOn(), content.milestones(), content.payments()));
    var details = new Details(content.summary(), schedule.milestones(), schedule.payments(), content.deliveryCycle(),
        actor.employeeId(), partyA, partyB, side);
    var material = new ContractFile.Material(draft.original() == null ? 0 : 1, content.amount(), content.currency(), content.amountSource(),
        content.technicalExcerpt(), content.technicalSource(), draft.original() == null ? null : draft.filename(), draft.original(), lifecycle.signedOn(), details);
    return register.registerIntake(contract, access.organizationId(), material, lifecycle);
  }

  private static InputStream stream(byte[] bytes) {
    return bytes == null ? null : new ByteArrayInputStream(bytes);
  }

  public static InputStream nonEmpty(InputStream file) throws IOException {
    if (file == null) throw new IllegalArgumentException("请选择合同原件");
    var source = new PushbackInputStream(file);
    int first = source.read();
    if (first == -1) throw new IllegalArgumentException("合同文件为空，请重新选择");
    source.unread(first);
    return source;
  }

  static String filename(String name) {
    var filename = ContractFile.text(name, 180);
    if (filename.contains("/") || filename.contains("\\") || filename.codePoints().anyMatch(Character::isISOControl))
      throw new IllegalArgumentException("合同文件名无效");
    return filename;
  }

  static String extension(String filename) {
    int dot = filename.lastIndexOf('.');
    var ext = dot < 0 ? "" : filename.substring(dot + 1).toLowerCase(Locale.ROOT);
    return switch (ext) {
      case "pdf", "docx", "txt" -> ext;
      default -> throw new IllegalArgumentException("请选择 PDF、DOCX 或 TXT 合同文件");
    };
  }
}
