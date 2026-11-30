package mailuo.workbench.business.invoices.adapter.out.mongo;

import static com.mongodb.client.model.Filters.*;
import com.mongodb.*;
import com.mongodb.client.*;
import com.mongodb.client.model.*;
import java.math.BigDecimal;
import java.util.*;
import mailuo.workbench.business.invoices.api.FinanceLedger;
import mailuo.workbench.business.invoices.api.FinanceLedger.Allocation;
import mailuo.workbench.business.invoices.api.FinanceLedger.PostingKind;
import mailuo.workbench.business.invoices.port.out.FinanceStore;
import mailuo.workbench.business.invoices.port.out.StatementStore;
import mailuo.workbench.business.invoices.api.BankStatement;
import mailuo.workbench.platform.directory.api.DirectoryReferenceGuard;
import org.bson.Document;
import org.bson.types.Decimal128;
import tools.jackson.databind.json.JsonMapper;

public final class MongoFinanceLedger implements FinanceStore, StatementStore, DirectoryReferenceGuard {
  private final MongoCollection<Document> flows;
  private final MongoCollection<Document> postings;
  private final MongoCollection<Document> batches;
  private final JsonMapper json;

  public MongoFinanceLedger(MongoDatabase db, JsonMapper json) {
    this.json = json;
    flows = db.getCollection("finance_cash_flows").withReadPreference(ReadPreference.primary()).withWriteConcern(WriteConcern.MAJORITY);
    postings = db.getCollection("invoices").withReadPreference(ReadPreference.primary()).withWriteConcern(WriteConcern.MAJORITY);
    batches = db.getCollection("finance_statement_imports").withReadPreference(ReadPreference.primary()).withWriteConcern(WriteConcern.MAJORITY);
    flows.createIndex(Indexes.ascending("organizationId","referenceKey"), new IndexOptions().unique(true));
    flows.createIndex(Indexes.compoundIndex(Indexes.ascending("organizationId"), Indexes.descending("bookedOn","_id")));
    postings.createIndex(Indexes.ascending("cashReverses"),
        new IndexOptions().unique(true).partialFilterExpression(exists("cashReverses")));
    for (Side side : Side.values()) {
      String key = key(side);
      // Original positive-only ledgers used the preceding total as cursor. Retain the index and grow that cursor for reversals too.
      postings.createIndex(Indexes.ascending(key,key+"Before"),
          new IndexOptions().unique(true).partialFilterExpression(exists(key)));
    }
  }
  private static String key(Side side) { return side == Side.FLOW ? "cashFlowId" : "cashInvoiceId"; }
  static void protectVoid(Document document, String invoiceId) {
    document.append(key(Side.INVOICE),invoiceId).append(key(Side.INVOICE)+"Before",new Decimal128(BigDecimal.ZERO));
  }
  private BookedFlow readFlow(Document doc) { return json.readValue(doc.getString("flow"),BookedFlow.class); }
  private Allocation readAllocation(Document doc) { return json.readValue(doc.getString("posting"),Allocation.class); }
  public Optional<BookedFlow> flow(String id) { return Optional.ofNullable(flows.find(eq("_id",id)).first()).map(this::readFlow); }
  public Optional<Batch> batch(String id) {
    return Optional.ofNullable(batches.find(eq("_id",id)).first()).map(doc -> new Batch(id,
        json.readValue(doc.getString("input"),BankStatement.Input.class),doc.getString("createdBy"),
        doc.getDate("createdAt").toInstant(),doc.containsKey("startedAt")));
  }
  public boolean insertBatch(Batch batch) {
    return insert(batches,new Document("_id",batch.id()).append("organizationId",batch.input().organizationId())
        .append("createdBy",batch.createdBy()).append("createdAt",Date.from(batch.createdAt()))
        .append("input",json.writeValueAsString(batch.input())));
  }
  public void markStarted(String id,java.time.Instant at) {
    batches.updateOne(and(eq("_id",id),exists("startedAt",false)),Updates.set("startedAt",Date.from(at)));
  }
  public Map<String,BookedFlow> flowsByReference(String organizationId,Set<String> keys) {
    var result = new HashMap<String,BookedFlow>();
    if (!keys.isEmpty()) flows.find(and(eq("organizationId",organizationId),in("referenceKey",keys)))
        .forEach(doc -> result.put(doc.getString("referenceKey"),readFlow(doc)));
    return result;
  }
  public boolean insertFlow(BookedFlow flow) {
    var input = flow.entry();
    var doc = new Document("_id",flow.id()).append("organizationId",input.organizationId())
        .append("referenceKey",FinanceLedger.key(input.reference())).append("bookedOn",input.bookedOn())
        .append("createdBy",flow.employeeId()).append("flow",json.writeValueAsString(flow));
    return insert(flows,doc);
  }
  public List<BookedFlow> flows(String org, int offset, int limit) {
    return flows.find(eq("organizationId",org)).sort(Indexes.descending("bookedOn","_id"))
        .skip(offset).limit(limit).map(this::readFlow).into(new ArrayList<>());
  }
  private static Document postingId(String flowId, String requestId) {
    return new Document("cashFlow",flowId).append("request",requestId);
  }
  public Optional<Allocation> allocation(String flowId, String requestId) {
    return Optional.ofNullable(postings.find(eq("_id",postingId(flowId,requestId))).first()).map(this::readAllocation);
  }
  public List<Allocation> history(Side side, String id) {
    String key = key(side);
    return postings.find(and(eq(key,id),exists("posting"))).sort(Indexes.descending(key+"Before"))
        .map(this::readAllocation).into(new ArrayList<>());
  }
  public boolean reversed(String flowId,String allocationId) {
    return postings.find(eq("cashReverses",postingId(flowId,allocationId))).projection(Projections.include("_id")).first() != null;
  }
  public Balance balance(Side side, String id) {
    String key = key(side);
    var tail = postings.find(and(eq(key,id),exists("posting"))).sort(Indexes.descending(key+"Before"))
        .projection(Projections.include(key+"Before",key+"After",key+"NetAfter")).limit(1).first();
    if (tail == null) return Balance.EMPTY;
    var position = tail.get(key+"After",Decimal128.class).bigDecimalValue();
    var net = tail.get(key+"NetAfter",Decimal128.class);
    if (net != null) return new Balance(position,net.bigDecimalValue());
    // A positive-only writer may have appended after an upgrade. Replay its movement from the most recent net checkpoint.
    var previous = postings.find(and(eq(key,id),lt(key+"Before",tail.get(key+"Before")),exists(key+"NetAfter")))
        .sort(Indexes.descending(key+"Before")).projection(Projections.include(key+"After",key+"NetAfter")).first();
    if (previous == null) return new Balance(position,position);
    var correction = previous.get(key+"After",Decimal128.class).bigDecimalValue()
        .subtract(previous.get(key+"NetAfter",Decimal128.class).bigDecimalValue());
    return new Balance(position,position.subtract(correction));
  }
  private static void putBalance(Document doc,String key,Balance before,BigDecimal delta) {
    doc.append(key+"Before",new Decimal128(before.position()))
        .append(key+"After",new Decimal128(before.position().add(delta.abs())))
        .append(key+"NetAfter",new Decimal128(before.net().add(delta)));
  }
  public boolean append(Allocation item, Balance flowBefore, Balance invoiceBefore) {
    var doc = new Document("_id",postingId(item.flowId(),item.id())).append("cashFlowId",item.flowId())
        .append("cashInvoiceId",item.invoiceId())
        .append("postingBy",item.createdBy()).append("posting",json.writeValueAsString(item));
    if (item.kind() == PostingKind.REVERSAL) doc.append("cashReverses",postingId(item.flowId(),item.originalAllocationId()));
    putBalance(doc,key(Side.FLOW),flowBefore,item.netAmount());
    putBalance(doc,key(Side.INVOICE),invoiceBefore,item.netAmount());
    return insert(postings,doc);
  }
  private static boolean insert(MongoCollection<Document> collection, Document doc) {
    try { collection.insertOne(doc); return true; }
    catch (MongoWriteException failure) {
      if (failure.getError().getCategory() == ErrorCategory.DUPLICATE_KEY) return false;
      throw failure;
    }
  }
  public void checkPersonDeletion(String id) {
    if (batches.countDocuments(eq("createdBy",id),new CountOptions().limit(1)) != 0 ||
        flows.countDocuments(eq("createdBy",id),new CountOptions().limit(1)) != 0 ||
        postings.countDocuments(eq("postingBy",id),new CountOptions().limit(1)) != 0)
      throw new IllegalStateException("人员仍被资金流水或核销记录引用");
  }
  public void checkOrganizationDeletion(String id) {
    if (flows.countDocuments(eq("organizationId",id),new CountOptions().limit(1)) != 0 ||
        batches.countDocuments(eq("organizationId",id),new CountOptions().limit(1)) != 0)
      throw new IllegalStateException("部门仍有财务资金流水或银行导入批次");
  }
}
