package mailuo.workbench.business.contracts.adapter.out.mongo;

import static com.mongodb.client.model.Filters.and;
import static com.mongodb.client.model.Filters.eq;
import static com.mongodb.client.model.Sorts.ascending;
import static com.mongodb.client.model.Updates.combine;
import static com.mongodb.client.model.Updates.set;
import static com.mongodb.client.model.Updates.unset;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.UUID;
import mailuo.workbench.business.contracts.api.ContractIntake.AgentResult;
import mailuo.workbench.business.contracts.api.ContractIntake.AgentSource;
import mailuo.workbench.business.contracts.api.ContractIntake.ExtractionProgress;
import mailuo.workbench.business.contracts.api.ContractIntake.ExtractionResult;
import mailuo.workbench.business.contracts.api.ContractIntake.Preview;
import mailuo.workbench.business.contracts.api.ContractIntake.TextBatch;
import mailuo.workbench.business.contracts.api.ContractIntake.Session;
import mailuo.workbench.business.contracts.api.ContractIntake.SessionTurn;
import mailuo.workbench.business.contracts.port.out.ContractAgentSessions;
import org.bson.Document;
import tools.jackson.databind.json.JsonMapper;

/** Contract agent history is kept separately from personal chat and checked against contract access on read. */
public final class MongoContractAgentSessions implements ContractAgentSessions {
  private final MongoCollection<Document> sessions;
  private final MongoCollection<Document> turns;
  private final MongoCollection<Document> sources;
  private final MongoCollection<Document> ocrPages;
  private final JsonMapper json;
  private final Clock clock;

  public MongoContractAgentSessions(MongoDatabase db, JsonMapper json, Clock clock) {
    this.sessions = db.getCollection("contract_intake_agent_sessions");
    this.turns = db.getCollection("contract_intake_agent_turns");
    this.sources = db.getCollection("contract_intake_agent_sources");
    this.ocrPages = db.getCollection("contract_intake_agent_ocr_pages");
    this.ocrPages.createIndex(ascending("sessionId", "page"), new com.mongodb.client.model.IndexOptions().unique(true));
    this.turns.createIndex(ascending("sessionId", "recordedAt", "_id"));
    this.sources.createIndex(ascending("sessionId", "_id"));
    var expiration = new com.mongodb.client.model.IndexOptions().expireAfter(0L, java.util.concurrent.TimeUnit.SECONDS);
    this.sessions.createIndex(ascending("expiresAt"), expiration);
    this.sources.createIndex(ascending("expiresAt"), expiration);
    this.ocrPages.createIndex(ascending("expiresAt"), expiration);
    this.turns.createIndex(ascending("expiresAt"), expiration);
    this.json = json;
    this.clock = clock;
  }

  @Override public void start(UUID id, String owner, String customer) {
    start(id, owner, customer, null);
  }

  @Override public void start(UUID id, String owner, String customer, LocalDate referenceOn) {
    var row = new Document("_id", id.toString()).append("owner", owner).append("customer", customer);
    if (referenceOn != null) row.append("referenceOn", referenceOn.toString());
    if (customer == null) row.append("expiresAt", expiration());
    sessions.insertOne(row);
  }

  @Override public LocalDate referenceDate(UUID id, String owner) {
    var row = sessions.find(and(eq("_id", id.toString()), eq("owner", owner))).first();
    if (row == null) throw new IllegalArgumentException("合同录入会话不存在");
    String date = row.getString("referenceOn");
    return date == null ? null : LocalDate.parse(date);
  }

  @Override public String customer(UUID id, String owner) {
    var session = sessions.find(and(eq("_id", id.toString()), eq("owner", owner))).first();
    if (session == null) throw new IllegalArgumentException("合同录入会话不存在");
    return session.getString("customer");
  }

  @Override public void associate(UUID id, String owner, String customer) {
    var scope = and(eq("_id", id.toString()), eq("owner", owner));
    var result = sessions.findOneAndUpdate(scope, combine(set("customer", customer), unset("expiresAt")));
    if (result == null) throw new IllegalArgumentException("合同录入会话不存在");
    sources.updateMany(generation(id, result.getString("sourceGeneration")), unset("expiresAt"));
    ocrPages.updateMany(eq("sessionId", id.toString()), unset("expiresAt"));
    turns.updateMany(eq("sessionId", id.toString()), unset("expiresAt"));
  }

  @Override public void ensureFollowUp(UUID id, String owner, String customerId, String contractId) {
    sessions.updateOne(eq("_id", id.toString()), new Document("$setOnInsert", new Document("owner", owner)
        .append("customer", customerId).append("contractId", contractId)), new com.mongodb.client.model.UpdateOptions().upsert(true));
    customer(id, owner);
  }

  @Override public java.util.List<SessionTurn> followUpTurns(UUID id, String owner) {
    if (sessions.find(and(eq("_id", id.toString()), eq("owner", owner))).first() == null) return java.util.List.of();
    return history(id, owner).turns();
  }

  @Override public Session history(UUID id, String owner) {
    var customer = customer(id, owner);
    var history = new ArrayList<SessionTurn>();
    for (var row : turns.find(eq("sessionId", id.toString())).sort(ascending("recordedAt", "_id"))) {
      history.add(new SessionTurn(row.getString("instruction"),
          json.readValue(row.get("result", Document.class).toJson(), AgentResult.class), row.getString("recordedAt")));
    }
    return new Session(id.toString(), customer, history);
  }

  @Override public void append(UUID id, String owner, String instruction, AgentResult result) {
    var row = new Document("sessionId", id.toString()).append("instruction", instruction)
        .append("result", Document.parse(json.writeValueAsString(result))).append("recordedAt", clock.instant().toString());
    if (customer(id, owner) == null) row.append("expiresAt", expiration());
    turns.insertOne(row);
  }

  @Override public void saveSource(UUID id, String owner, ExtractionResult result, boolean initial) {
    var filter = and(eq("_id", id.toString()), eq("owner", owner));
    var session = sessions.find(filter).first();
    if (session == null) throw new IllegalArgumentException("合同录入会话不存在");
    boolean awaitingCustomer = session.getString("customer") == null;
    String previous = session.getString("sourceGeneration");
    String revision = initial ? UUID.randomUUID().toString() : previous;
    for (var page : result.ocrPages().values()) {
      var body = Document.parse(json.writeValueAsString(page)).append("sessionId", id.toString());
      if (awaitingCustomer) body.append("expiresAt", expiration());
      ocrPages.replaceOne(and(eq("sessionId", id.toString()), eq("page", page.page())), body,
          new com.mongodb.client.model.ReplaceOptions().upsert(true));
    }
    for (var batch : result.source().batches()) {
      var body = Document.parse(json.writeValueAsString(batch));
      if (initial || awaitingCustomer) body.append("expiresAt", expiration());
      if (revision != null) body.append("generation", revision);
      sources.updateOne(and(generation(id, revision), eq("text", batch.text())),
          new Document("$setOnInsert", body.append("sessionId", id.toString())),
          new com.mongodb.client.model.UpdateOptions().upsert(true));
    }
    var progress = set("progress", Document.parse(json.writeValueAsString(result.progress())));
    var updated = sessions.updateOne(and(filter, eq("sourceGeneration", previous)), initial
        ? combine(progress, set("sourceGeneration", revision), set("preview",
            Document.parse(json.writeValueAsString(result.source().preview()))))
        : progress);
    if (updated.getMatchedCount() != 1) throw new IllegalStateException("合同识别原文已更新，请重新打开核对");
    if (initial) {
      if (!awaitingCustomer) sources.updateMany(generation(id, revision), unset("expiresAt"));
      sources.updateMany(generation(id, previous), set("expiresAt", expiration()));
    }
  }

  private java.util.Date expiration() {
    return java.util.Date.from(clock.instant().plus(java.time.Duration.ofHours(2)));
  }

  @Override public ExtractionResult source(UUID id, String owner) {
    var session = sessions.find(and(eq("_id", id.toString()), eq("owner", owner))).first();
    if (session == null || session.get("preview") == null)
      throw new IllegalArgumentException("合同录入会话不存在或原文尚未准备完成");
    var batches = new ArrayList<TextBatch>();
    for (var value : sources.find(generation(id, session.getString("sourceGeneration"))).sort(ascending("_id"))) {
      batches.add(new TextBatch(value.getString("firstSource"), value.getString("lastSource"), value.getString("text")));
    }
    var preview = json.readValue(session.get("preview", Document.class).toJson(), Preview.class);
    var status = json.readValue(session.get("progress", Document.class).toJson(), ExtractionProgress.class);
    return new ExtractionResult(id, status, new AgentSource(preview, batches));
  }

  @Override public TextBatch sourceBatch(UUID id, String owner, int index) {
    var session = sessions.find(and(eq("_id", id.toString()), eq("owner", owner))).first();
    if (index < 0 || session == null || session.get("preview") == null) throw new IllegalArgumentException("Harness 批次不存在");
    var row = sources.find(generation(id, session.getString("sourceGeneration"))).sort(ascending("_id")).skip(index).first();
    if (row == null) throw new IllegalArgumentException("Harness 批次不存在");
    return new TextBatch(row.getString("firstSource"), row.getString("lastSource"), row.getString("text"));
  }

  @Override public mailuo.workbench.business.contracts.api.ContractIntake.OcrPage ocrPage(UUID id, String owner, int page) {
    customer(id, owner); // Same session ownership as the original OCR text; never a public geometry cache.
    var row = ocrPages.find(and(eq("sessionId", id.toString()), eq("page", page))).first();
    if (row == null) return null; // Older readings can still open the page without claiming an exact highlight.
    row.remove("_id"); row.remove("sessionId"); row.remove("expiresAt");
    return json.readValue(row.toJson(), mailuo.workbench.business.contracts.api.ContractIntake.OcrPage.class);
  }

  @Override public void saveOcrPage(UUID id, String owner, mailuo.workbench.business.contracts.api.ContractIntake.OcrPage page) {
    String customer = customer(id, owner);
    var body = Document.parse(json.writeValueAsString(page)).append("sessionId", id.toString());
    if (customer == null) body.append("expiresAt", expiration());
    ocrPages.replaceOne(and(eq("sessionId", id.toString()), eq("page", page.page())), body,
        new com.mongodb.client.model.ReplaceOptions().upsert(true));
  }

  private static org.bson.conversions.Bson generation(UUID id, String revision) {
    return and(eq("sessionId", id.toString()), eq("generation", revision));
  }
}

