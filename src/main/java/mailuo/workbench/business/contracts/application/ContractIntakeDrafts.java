package mailuo.workbench.business.contracts.application;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import mailuo.workbench.business.contracts.api.ContractIntake;
import mailuo.workbench.business.contracts.api.ContractRecord;
import mailuo.workbench.business.contracts.port.out.ContractIntakeDraftStore;
import mailuo.workbench.business.contracts.port.out.ContractIntakeDraftStore.Draft;
import mailuo.workbench.platform.evidence.api.OriginalFiles;
import mailuo.workbench.platform.identity.api.Actor;
import tools.jackson.databind.JsonNode;

public final class ContractIntakeDrafts {
  public record Upload(String filename) {}
  public record Save(long version, JsonNode fields) {}
  public record Attach(long version, String filename) {}
  public record View(UUID id, String filename, long version, JsonNode fields, ContractRecord registered, String referenceOn, boolean hasOriginal) {
    public View(UUID id, String filename, long version, JsonNode fields, ContractRecord registered) {
      this(id, filename, version, fields, registered, null, true);
    }

    public View forReviewOn(java.time.LocalDate date) {
      return new View(id, filename, version, fields, registered, date.toString(), hasOriginal);
    }
  }
  public record Original(String filename, long size, InputStream stream) {}
  public record Register(long version, String number, boolean noNumber, String title, String customerId, String partyA,
                         String partyB, String ourSide, ContractIntake.Content content,
                         mailuo.workbench.business.contracts.api.ContractLifecycle.Initial lifecycle) {}

  private final ContractIntakeService intake;
  private final OriginalFiles originals;
  private final ContractIntakeDraftStore store;

  public ContractIntakeDrafts(ContractIntakeService intake, OriginalFiles originals, ContractIntakeDraftStore store) {
    this.intake = intake;
    this.originals = originals;
    this.store = store;
  }

  public View upload(Actor actor, Upload input, InputStream stream) throws IOException {
    intake.requireIntakeSession(actor, null);
    String filename = ContractIntakeService.filename(input.filename());
    ContractIntakeService.extension(filename);
    var original = originals.put(ContractIntakeService.nonEmpty(stream));
    var draft = new Draft(UUID.randomUUID(), filename, 0, original, null, null);
    store.insert(actor.employeeId(), draft);
    return view(draft);
  }

  public View create(Actor actor) {
    intake.requireWorkingDraft(actor, null, false);
    var draft = new Draft(UUID.randomUUID(), "未上传原件", 0, null, null, null);
    store.insert(actor.employeeId(), draft);
    return view(draft);
  }

  public View attachOriginal(Actor actor, UUID id, Attach input, InputStream stream) throws IOException {
    var draft = require(actor, id);
    if (draft.registered() != null || draft.version() != input.version() || draft.original() != null)
      throw new IllegalStateException("当前草稿已有原件或内容更新，请重新打开，勿重复上传");
    intake.requireIntakeSession(actor, null);
    String filename = ContractIntakeService.filename(input.filename());
    ContractIntakeService.extension(filename);
    var original = originals.put(ContractIntakeService.nonEmpty(stream));
    if (!store.attachOriginal(actor.employeeId(), id, input.version(), filename, original))
      throw new IllegalStateException("草稿已有更新，请重新打开");
    return view(new Draft(id, filename, input.version() + 1, original, draft.fields(), null));
  }

  public List<ContractIntakeDraftStore.Summary> recent(Actor actor) {
    return recent(actor, false, 0);
  }

  public List<ContractIntakeDraftStore.Summary> recent(Actor actor, boolean includeRegistered, int offset) {
    intake.requireWorkingDraft(actor, null, false);
    if (offset < 0) throw new IllegalArgumentException("草稿列表偏移量无效");
    return store.recent(actor.employeeId(), includeRegistered, offset);
  }

  public View get(Actor actor, UUID id) { return view(require(actor, id)); }

  public Original openOriginal(Actor actor, UUID id) throws IOException {
    var draft = require(actor, id);
    if (draft.registered() != null) throw new IllegalStateException("合同已登记，请从台账打开原件");
    if (draft.original() == null) throw new IllegalStateException("当前草稿尚未上传原件");
    return new Original(draft.filename(), draft.original().size(), originals.openVerified(draft.original()));
  }

  /** Backfill only the requested page of an older draft; the original and owning session must agree. */
  public ContractIntake.OcrPage rebuildGeometry(Actor actor, UUID id, UUID extractionId, int page) throws IOException {
    var draft = require(actor, id);
    if (draft.fields() == null || !extractionId.toString().equals(draft.fields().path("retryId").asText()))
      throw new IllegalArgumentException("请先保存当前草稿，再定位原文");
    if (draft.registered() != null) throw new IllegalStateException("合同已登记，请从台账打开原件");
    try (var stream = originals.openVerified(draft.original())) {
      return intake.pageGeometry(actor, draft.filename(), stream, page);
    }
  }

  public View save(Actor actor, UUID id, Save input) {
    var draft = require(actor, id);
    if (input == null || input.fields() == null || !input.fields().isObject())
      throw new IllegalArgumentException("草稿内容无效");
    intake.requireWorkingDraft(actor, null, draft.original() != null || hasContent(input.fields()));
    requireConfirmedCustomer(actor, input.fields(), draft.original() != null || hasContent(input.fields()));
    if (draft.registered() != null || !store.save(actor.employeeId(), id, input.version(), input.fields()))
      throw new IllegalStateException("草稿已有更新，请重新打开");
    return view(new Draft(id, draft.filename(), input.version() + 1, draft.original(), input.fields(), null));
  }

  public ContractIntake.ExtractionResult read(Actor actor, UUID id, Consumer<ContractIntake.ExtractionProgress> progress) throws IOException {
    var draft = require(actor, id);
    if (draft.registered() != null) throw new IllegalStateException("合同已登记");
    if (draft.original() == null) throw new IllegalStateException("请先上传这份草稿的合同原件");
    try (var source = originals.openVerified(draft.original())) {
      return intake.extractWithProgress(actor, new ContractIntake.Source(null, draft.filename(), null),
          source, true, true, progress);
    }
  }

  public ContractRecord register(Actor actor, UUID id, Register input) {
    var draft = require(actor, id);
    if (draft.registered() != null) {
      intake.requireWorkingDraft(actor, draft.registered().customerId(), draft.original() != null || hasContent(draft.fields()));
      return draft.registered();
    }
    if (draft.version() != input.version()) throw new IllegalStateException("草稿已有更新，请重新打开");
    var record = intake.recordDraft(actor, draft, input);
    store.finish(actor.employeeId(), id, record);
    return record;
  }

  private Draft require(Actor actor, UUID id) {
    intake.requireWorkingDraft(actor, null, false);
    var draft = store.find(actor.employeeId(), id).orElseThrow(() -> new IllegalArgumentException("合同草稿不存在"));
    intake.requireWorkingDraft(actor, null, draft.original() != null || hasContent(draft.fields()));
    requireConfirmedCustomer(actor, draft.fields(), draft.original() != null || hasContent(draft.fields()));
    return draft;
  }

  private void requireConfirmedCustomer(Actor actor, JsonNode fields, boolean material) {
    if (fields != null && fields.path("customerConfirmed").asBoolean()) {
      String customer = fields.at("/customer/id").asText("");
      if (customer.isBlank()) throw new IllegalArgumentException("请选择客户");
      intake.requireWorkingDraft(actor, customer, material);
    }
  }

  private static boolean hasContent(JsonNode fields) {
    if (fields == null) return false;
    for (String path : List.of("/review/content", "/suggested/content")) {
      var content = fields.at(path);
      if (content.isObject() && content.propertyStream().anyMatch(entry -> {
        var value = entry.getValue();
        return value.isArray() ? !value.isEmpty() : !value.isNull() && !value.asText("").isBlank();
      })) return true;
    }
    return false;
  }

  private static View view(Draft draft) {
    return new View(draft.id(), draft.filename(), draft.version(), draft.fields(), draft.registered(), null, draft.original() != null);
  }
}
