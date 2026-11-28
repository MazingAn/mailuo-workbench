package mailuo.workbench.business.contracts.adapter.out.mongo;

import static com.mongodb.client.model.Filters.eq;
import static com.mongodb.client.model.Filters.and;
import static com.mongodb.client.model.Filters.or;
import static com.mongodb.client.model.Updates.*;
import static com.mongodb.client.model.Indexes.ascending;
import static com.mongodb.client.model.Projections.include;

import com.mongodb.ErrorCategory;
import com.mongodb.MongoCommandException;
import com.mongodb.MongoWriteException;
import com.mongodb.ReadPreference;
import com.mongodb.WriteConcern;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.IndexOptions;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import mailuo.workbench.business.contracts.api.ContractRecord;
import mailuo.workbench.business.contracts.api.ContractFile.*;
import mailuo.workbench.business.contracts.api.ContractIntake.Clause;
import mailuo.workbench.business.contracts.api.ContractIntake.Details;
import mailuo.workbench.business.contracts.api.ContractLifecycle.Event;
import mailuo.workbench.business.contracts.api.ContractLifecycle.Snapshot;
import mailuo.workbench.business.contracts.api.ContractLifecycle.Status;
import mailuo.workbench.platform.evidence.api.OriginalBlob;
import mailuo.workbench.business.contracts.port.out.ContractMaterials;
import mailuo.workbench.business.contracts.port.out.ContractLifecycleStore;
import org.bson.conversions.Bson;
import mailuo.workbench.business.contracts.port.out.ContractRegister;
import mailuo.workbench.business.contracts.port.out.SignedContractRegister;
import org.bson.Document;

public final class MongoContractRegister implements ContractRegister, ContractMaterials, ContractLifecycleStore, SignedContractRegister {
  private static final com.mongodb.client.model.Collation EXACT = com.mongodb.client.model.Collation.builder()
      .locale("en").collationStrength(com.mongodb.client.model.CollationStrength.SECONDARY).build();
  private final MongoCollection<Document> contracts;
  private final MongoCollection<Document> revisions;

  public MongoContractRegister(MongoDatabase db) {
    contracts = db.getCollection("contract_register")
        .withReadPreference(ReadPreference.primary()).withWriteConcern(WriteConcern.MAJORITY);
    contracts.createIndex(ascending("number", "deletion.key"), new IndexOptions().unique(true));
    // The replacement index protects active numbers before the legacy index is removed.
    try { contracts.dropIndex("number_1"); }
    catch (MongoCommandException failure) {
      if (failure.getErrorCode() != 27) throw failure;
    }
    contracts.createIndex(ascending("customerId", "_id"));
    contracts.createIndex(ascending("organizationId", "_id"));
    contracts.createIndex(ascending("organizationId", "lifecycle.status", "_id"));
    contracts.createIndex(ascending("title", "_id"), new IndexOptions().name("exact_title_ci").collation(EXACT));
    contracts.createIndex(ascending("number", "_id"), new IndexOptions().name("exact_number_ci").collation(EXACT));
    revisions = db.getCollection("contract_review_materials")
        .withReadPreference(ReadPreference.primary()).withWriteConcern(WriteConcern.MAJORITY);
  }

  @Override
  public ContractRecord register(ContractRecord record) {
    return register(record,null);
  }

  @Override
  public ContractRecord register(ContractRecord record, String organizationId) {
    return insert(record, organizationId, null, null);
  }

  @Override
  public ContractRecord register(ContractRecord record, String organizationId, Snapshot lifecycle) {
    return insert(record, organizationId, null, lifecycle);
  }

  @Override
  public ContractRecord registerIntake(ContractRecord record, String organizationId, Material draft, Snapshot lifecycle) {
    return insert(record, organizationId, draft, lifecycle);
  }

  private ContractRecord insert(ContractRecord record, String organizationId, Material draft, Snapshot lifecycle) {
    var row = new Document("_id", record.id()).append("number", record.number())
        .append("title", record.title()).append("customerId", record.customerId())
        .append("version", record.version()).append("organizationId", organizationId);
    if (draft != null) row.append("draft", document(draft));
    if (lifecycle != null) row.append("lifecycle", lifecycleDocument(lifecycle));
    try {
      contracts.insertOne(row);
    } catch (MongoWriteException e) {
      if (e.getError().getCategory() != ErrorCategory.DUPLICATE_KEY) throw e;
      // 网络重试可返回同一登记，改内容或换 ID 重登同一编号均冲突。
      boolean same = draft == null ? find(record.id()).filter(record::equals).isPresent()
          : state(record.id()).filter(existing -> existing.record().equals(record)
              && organizationId.equals(existing.organizationId()) && draft.equals(existing.draft())
              && existing.lifecycle().hasSameRegistration(lifecycle)).isPresent();
      if (!same)
        throw new IllegalStateException("合同标识或合同编号已登记", e);
    }
    return record;
  }

  @Override
  public Optional<ContractRecord> find(String id) {
    return Optional.ofNullable(contracts.find(and(eq("_id", id), active()))
        .projection(include("number", "title", "customerId", "version")).first())
        .map(d -> new ContractRecord(d.getString("_id"), d.getString("number"), d.getString("title"),
            d.getString("customerId"), d.getLong("version")));
  }

  @Override
  public List<State> forCustomer(String customerId) {
    return contracts.find(and(eq("customerId", customerId), active())).sort(ascending("_id"))
        .projection(summaryFields()).map(this::decode).into(new ArrayList<>());
  }

  @Override
  public boolean hasContracts(String customerId) {
    return contracts.find(and(eq("customerId", customerId), active())).projection(include("_id")).first() != null;
  }

  public Optional<State> state(String id) {
    return Optional.ofNullable(contracts.find(and(eq("_id", id), active())).first()).map(this::decode);
  }

  private static Bson active() { return eq("deletion.key", null); }

  @Override public void delete(State before, String employee, Instant at) {
    var deletion = new Document("key", before.record().id()).append("employeeId", employee)
        .append("at", Date.from(at)).append("followUpsPending", true);
    change(before, set("deletion", deletion));
  }

  List<String> pendingRemovalAfter(String cursor, int limit) {
    return contracts.find(and(com.mongodb.client.model.Filters.gt("_id", cursor), eq("deletion.followUpsPending", true)))
        .sort(ascending("_id")).limit(limit).projection(include("_id"))
        .map(row -> row.getString("_id")).into(new ArrayList<>());
  }

  boolean isDeleted(String id) {
    return contracts.find(and(eq("_id", id), com.mongodb.client.model.Filters.exists("deletion.key")))
        .projection(include("_id")).first() != null;
  }

  void finishRemoval(String id) {
    contracts.updateOne(and(eq("_id", id), eq("deletion.followUpsPending", true)), set("deletion.followUpsPending", false));
  }

  void resumeRemoval(String id) {
    contracts.updateOne(and(eq("_id", id), eq("deletion.followUpsPending", false)), set("deletion.followUpsPending", true));
  }

  List<State> activeFollowUps(String cursor, int limit) {
    var open = com.mongodb.client.model.Filters.nin("lifecycle.status", Status.COMPLETED.name(), Status.TERMINATED.name());
    var missingEvidence = and(eq("lifecycle.status", Status.COMPLETED.name()), or(
        com.mongodb.client.model.Filters.elemMatch("draft.intake.milestones", eq("actualOn", null)),
        com.mongodb.client.model.Filters.elemMatch("draft.intake.payments", eq("actualOn", null))));
    return contracts.find(and(com.mongodb.client.model.Filters.gt("_id",cursor), active(),
        com.mongodb.client.model.Filters.exists("draft.intake"),
        or(open, missingEvidence)))
        .sort(ascending("_id")).limit(limit).map(this::decode).into(new ArrayList<>());
  }

  @Override
  public Optional<SubmittedVersion> submittedVersion(String id, long revision) {
    var row = revisions.find(eq("_id", id + ":" + revision))
        .projection(include("submittedBy", "organizationId", "material.signedOn", "hadPublishedMaterial")).first();
    if (row == null) return Optional.empty();
    return Optional.of(new SubmittedVersion(row.getString("submittedBy"), row.getString("organizationId"),
        row.getEmbedded(List.of("material", "signedOn"), String.class), row.getBoolean("hadPublishedMaterial", false)));
  }

  public Set<String> organizations() {
    return Set.copyOf(contracts.distinct("organizationId",and(active(),com.mongodb.client.model.Filters.type("organizationId",org.bson.BsonType.STRING)),String.class)
        .into(new ArrayList<>()));
  }
  public List<State> after(String cursor, int limit, Set<String> organizations, boolean legacy, boolean reviewOnly,
      Status fulfillmentStatus) {
    var scope = com.mongodb.client.model.Filters.in("organizationId",organizations);
    if (legacy) scope = com.mongodb.client.model.Filters.or(scope,eq("organizationId",null));
    var condition = and(com.mongodb.client.model.Filters.gt("_id",cursor),scope,active());
    if (reviewOnly) condition = and(condition,com.mongodb.client.model.Filters.ne("submittedBy",null));
    if (fulfillmentStatus != null)
      condition = and(condition, fulfillmentStatus == Status.UNRECORDED
          ? or(eq("lifecycle.status", null), eq("lifecycle.status", Status.UNRECORDED.name()))
          : eq("lifecycle.status", fulfillmentStatus.name()));
    return contracts.find(condition).sort(ascending("_id"))
        .projection(summaryFields())
        .limit(limit).map(this::decode).into(new ArrayList<>());
  }

  private static Bson summaryFields() {
    return include("number","title","customerId","organizationId","version","submittedBy","approvalId",
        "lifecycle.version","lifecycle.status","lifecycle.signedOn","lifecycle.signedOnRestricted","lifecycle.effectiveOn",
        "draft.revision","draft.digest","draft.size","draft.policy","draft.signedOn",
        "published.revision","published.digest","published.size","published.policy","published.signedOn");
  }

  @Override public java.util.stream.Stream<State> registeredDates(String customerId) {
    var filter = customerId == null ? active() : and(active(), eq("customerId", customerId));
    return registrations(filter, summaryFields());
  }

  @Override public java.util.stream.Stream<State> registeredPrices() {
    return registrations(active(), priceFields());
  }

  private java.util.stream.Stream<State> registrations(Bson filter, Bson fields) {
    var cursor = contracts.find(filter).sort(ascending("_id")).projection(fields)
        .batchSize(100).map(this::decode).iterator();
    var rows = java.util.Spliterators.spliteratorUnknownSize(cursor, java.util.Spliterator.ORDERED);
    return java.util.stream.StreamSupport.stream(rows, false).onClose(cursor::close);
  }

  private static Bson priceFields() {
    return com.mongodb.client.model.Projections.fields(summaryFields(),
        include("draft.amount", "draft.currency", "published.amount", "published.currency"));
  }

  @Override public Optional<State> registeredPrice(String id) {
    return Optional.ofNullable(contracts.find(and(active(), eq("_id", id))).projection(priceFields()).first()).map(this::decode);
  }

  @Override public java.util.stream.Stream<State> named(List<String> terms) {
    var match = or(com.mongodb.client.model.Filters.in("title", terms), com.mongodb.client.model.Filters.in("number", terms));
    var cursor = contracts.find(and(active(), match)).collation(EXACT).projection(summaryFields()).batchSize(50).map(this::decode).iterator();
    var rows = java.util.Spliterators.spliteratorUnknownSize(cursor, java.util.Spliterator.NONNULL);
    return java.util.stream.StreamSupport.stream(rows, false).onClose(cursor::close);
  }

  private State decode(Document row) {
    var record = new ContractRecord(row.getString("_id"), row.getString("number"), row.getString("title"),
        row.getString("customerId"), row.getLong("version"));
    var materialRow = row.get("draft", Document.class);
    var draft = materialRow == null ? new Material(0,null,null,null,null,null,null,null,null) : material(materialRow);
    return new State(record, row.getString("organizationId"), draft, row.getString("submittedBy"),
        row.getString("approvalId"), material(row.get("published", Document.class)),
        lifecycle(row.get("lifecycle", Document.class), draft.signedOn()));
  }

  @Override
  public boolean saveLifecycle(String contractId, long previousVersion, Snapshot next) {
    var version = previousVersion == 0 ? eq("lifecycle", null) : eq("lifecycle.version", previousVersion);
    return contracts.updateOne(and(eq("_id", contractId), version, active()), set("lifecycle", lifecycleDocument(next)))
        .getMatchedCount() == 1;
  }

  private static Document lifecycleDocument(Snapshot value) {
    return new Document("version", value.version()).append("status", value.status().name())
        .append("signedOn", value.signedOn()).append("signedOnRestricted", value.signedOnRestricted())
        .append("effectiveOn", value.effectiveOn())
        .append("history", value.history().stream().map(event ->
            new Document("from", event.from() == null ? null : event.from().name())
                .append("status", event.status().name()).append("effectiveOn", event.effectiveOn())
                .append("note", event.note()).append("recordedBy", event.recordedBy())
                .append("recordedAt", Date.from(event.recordedAt()))
                .append("materialRestricted", event.materialRestricted())).toList());
  }

  private static Snapshot lifecycle(Document value, String signedOn) {
    if (value == null) return Snapshot.unrecorded(signedOn);
    var history = value.getList("history", Document.class, List.of()).stream().map(event ->
        new Event(event.getString("from") == null ? null : Status.valueOf(event.getString("from")),
            Status.valueOf(event.getString("status")), event.getString("effectiveOn"), event.getString("note"),
            event.getString("recordedBy"), event.getDate("recordedAt").toInstant(),
            event.getBoolean("materialRestricted", true))).toList();
    return new Snapshot(value.getLong("version"), Status.valueOf(value.getString("status")), value.getString("signedOn"),
        value.getBoolean("signedOnRestricted", true), value.getString("effectiveOn"), history);
  }

  private static Material material(Document doc) {
    if (doc == null) return null;
    if (!"contracts.audience.v1".equals(doc.getString("policy"))) throw new IllegalStateException("合同材料发布策略不可用");
    var blob = doc.getString("digest") == null ? null : new OriginalBlob(doc.getString("digest"), doc.getLong("size"));
    return new Material(doc.getLong("revision"), doc.getString("amount"), doc.getString("currency"),
        doc.getString("amountSource"), doc.getString("technicalExcerpt"), doc.getString("technicalSource"), doc.getString("filename"), blob,
        doc.getString("signedOn"), intake(doc.get("intake", Document.class)));
  }

  private static Document document(Material value) {
    var doc = new Document("policy", "contracts.audience.v1").append("revision", value.revision()).append("amount", value.amount()).append("currency", value.currency())
        .append("amountSource", value.amountSource()).append("technicalExcerpt", value.technicalExcerpt())
        .append("technicalSource", value.technicalSource()).append("filename", value.filename()).append("signedOn", value.signedOn());
    if (value.original() != null) doc.append("digest", value.original().sha256()).append("size", value.original().size());
    if (value.intake() != null) {
      var intake = value.intake();
      doc.append("intake", new Document("summary", intake.summary())
          .append("milestones", intake.milestones().stream().map(MongoContractRegister::clause).toList())
          .append("payments", intake.payments().stream().map(MongoContractRegister::clause).toList())
          .append("deliveryCycle", intake.deliveryCycle()).append("recordedBy", intake.recordedBy())
          .append("partyA", intake.partyA()).append("partyB", intake.partyB()).append("ourSide", intake.ourSide()));
    }
    return doc;
  }

  private static Details intake(Document doc) {
    return doc == null ? null : new Details(doc.getString("summary"), clauses(doc, "milestones"),
        clauses(doc, "payments"), doc.getString("deliveryCycle"), doc.getString("recordedBy"),
        doc.getString("partyA"), doc.getString("partyB"), doc.getString("ourSide"));
  }

  private static List<Clause> clauses(Document doc, String key) {
    return doc.getList(key, Document.class, List.of()).stream()
        .map(value -> new Clause(value.getString("text"), value.getString("due"), value.getString("source"),
            value.getString("plannedOn"), value.getString("actualOn"), value.getString("actualSource"),
            value.getInteger("extensionMonths"), value.getString("expectedOn"))).toList();
  }

  private static Document clause(Clause clause) {
    return new Document("text", clause.text()).append("due", clause.due()).append("source", clause.source())
        .append("plannedOn", clause.plannedOn()).append("actualOn", clause.actualOn()).append("actualSource", clause.actualSource())
        .append("extensionMonths", clause.extensionMonths()).append("expectedOn", clause.expectedOn());
  }

  private Bson expected(State before) {
    var revision=before.draft().revision()==0?or(eq("draft.revision",null),eq("draft.revision",0L)):eq("draft.revision",before.draft().revision());
    return and(eq("_id", before.record().id()), active(), revision,
        eq("submittedBy", before.submittedBy()), eq("approvalId", before.approvalId()));
  }

  private void change(State before, Bson updates) {
    if (contracts.updateOne(expected(before), updates).getMatchedCount() != 1)
      throw new IllegalStateException("合同已改变，请刷新后重试");
  }

  public void save(State before, String org, Material next, Material published) {
    var updates = new ArrayList<Bson>(List.of(set("organizationId", org), set("draft", document(next)),
        unset("submittedBy"), unset("approvalId")));
    if (published != null) updates.add(set("published", document(published)));
    change(before, combine(updates));
  }
  public void freeze(State before, String submitter) {
    if (contracts.updateOne(expected(before), set("submittedBy", submitter)).getMatchedCount() == 1) return;
    var same = and(eq("_id", before.record().id()), active(), eq("draft.revision", before.draft().revision()),
        eq("submittedBy", submitter));
    if (contracts.find(same).projection(include("_id")).first() == null)
      throw new IllegalStateException("合同已改变，请刷新后重试");
  }
  public void archive(State state) {
    var snapshot = new Document("contractId", state.record().id()).append("organizationId", state.organizationId())
        .append("submittedBy", state.submittedBy()).append("material", document(state.draft()))
        .append("hadPublishedMaterial", state.published() != null);
    revisions.updateOne(eq("_id", state.record().id()+":"+state.draft().revision()), new Document("$setOnInsert", snapshot),
        new com.mongodb.client.model.UpdateOptions().upsert(true));
  }
  public void link(State before, String approvalId) {
    var same = and(eq("_id",before.record().id()),active(),eq("draft.revision",before.draft().revision()),eq("approvalId",approvalId));
    var linked = combine(set("approvalId",approvalId),set("organizationId",before.organizationId()));
    if (contracts.updateOne(com.mongodb.client.model.Filters.or(expected(before),same),linked).getMatchedCount() != 1)
      throw new IllegalStateException("合同送审状态已改变");
  }
}
