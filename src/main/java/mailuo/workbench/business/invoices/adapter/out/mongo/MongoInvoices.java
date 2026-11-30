package mailuo.workbench.business.invoices.adapter.out.mongo;

import static com.mongodb.client.model.Filters.*;
import com.mongodb.*;
import com.mongodb.client.*;
import com.mongodb.client.model.*;
import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;
import mailuo.workbench.business.invoices.api.InvoiceFile.*;
import mailuo.workbench.business.invoices.port.out.InvoiceStore;
import mailuo.workbench.platform.directory.api.DirectoryReferenceGuard;
import org.bson.Document;
import org.bson.conversions.Bson;
import tools.jackson.databind.json.JsonMapper;

public final class MongoInvoices implements InvoiceStore,DirectoryReferenceGuard {
  private final MongoCollection<Document> rows;private final JsonMapper json;
  public MongoInvoices(MongoDatabase database,JsonMapper json){
    this.json=json;rows=database.getCollection("invoices").withReadPreference(ReadPreference.primary()).withWriteConcern(WriteConcern.MAJORITY);
    rows.createIndex(Indexes.compoundIndex(Indexes.ascending("organizationId"),Indexes.descending("updatedAt","_id")));
    for(var key:List.of("customerId","contractId","projectId","peopleIds"))rows.createIndex(Indexes.ascending(key));
    rows.createIndex(Indexes.ascending("dedupeKey"),new IndexOptions().unique(true).partialFilterExpression(exists("dedupeKey")));
  }
  private Document document(Stored stored){
    var row=stored.invoice();var data=row.data();var people=new HashSet<String>(List.of(row.ownerId(),row.createdBy(),row.updatedBy()));
    if(row.confirmedBy()!=null)people.add(row.confirmedBy());row.attachments().forEach(a->people.add(a.uploadedBy()));
    var doc=new Document("_id",row.id()).append("version",row.version()).append("organizationId",row.organizationId()).append("ownerId",row.ownerId())
        .append("status",row.status().name()).append("customerId",data.links().customerId()).append("contractId",data.links().contractId()).append("projectId",data.links().projectId())
        .append("updatedAt",Date.from(row.updatedAt())).append("peopleIds",new ArrayList<>(people))
        .append("search",String.join(" ",Objects.requireNonNullElse(data.invoiceNumber(),""),Objects.requireNonNullElse(data.seller(),""),Objects.requireNonNullElse(data.buyer(),""),Objects.requireNonNullElse(data.notes(),"")))
        .append("data",json.writeValueAsString(stored));
    if(data.invoiceNumber()!=null&&data.seller()!=null){
      String key=Normalizer.normalize(data.direction()+"|"+Objects.requireNonNullElse(data.invoiceCode(),"")+"|"+data.invoiceNumber()+"|"+data.seller(),Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).replaceAll("\\s+","");doc.append("dedupeKey",key);
    }
    if (row.status() == mailuo.workbench.business.invoices.api.InvoiceFile.Status.VOIDED)
      MongoFinanceLedger.protectVoid(doc,row.id());
    return doc;
  }
  private Stored read(Document document){return json.readValue(document.getString("data"),Stored.class);}
  public Optional<Stored> find(String id){return Optional.ofNullable(rows.find(eq("_id",id)).first()).map(this::read);}
  public List<Stored> page(Scopes scopes,Filter filter,int offset,int limit){
    var allowed=new ArrayList<Bson>();if(!scopes.organizations().isEmpty())allowed.add(in("organizationId",scopes.organizations()));
    if(!scopes.selfOrganizations().isEmpty())allowed.add(and(in("organizationId",scopes.selfOrganizations()),eq("ownerId",scopes.employeeId())));
    if(allowed.isEmpty())return List.of();var query=new ArrayList<Bson>();query.add(or(allowed));
    if(filter.query()!=null&&!filter.query().isBlank())query.add(regex("search",Pattern.compile(Pattern.quote(filter.query().strip()),Pattern.CASE_INSENSITIVE|Pattern.UNICODE_CASE)));
    if(filter.customerId()!=null)query.add(eq("customerId",filter.customerId()));if(filter.contractId()!=null)query.add(eq("contractId",filter.contractId()));if(filter.projectId()!=null)query.add(eq("projectId",filter.projectId()));if(filter.status()!=null)query.add(eq("status",filter.status().name()));
    return rows.find(and(query)).sort(Indexes.descending("updatedAt","_id")).skip(offset).limit(limit).map(this::read).into(new ArrayList<>());
  }
  public boolean save(Stored stored,long expected){
    try{if(expected==0){rows.insertOne(document(stored));return true;}return rows.replaceOne(and(eq("_id",stored.invoice().id()),eq("version",expected)),document(stored)).getMatchedCount()==1;}
    catch(MongoWriteException conflict){
      if(conflict.getError().getCategory()!=ErrorCategory.DUPLICATE_KEY)throw conflict;
      if(stored.invoice().status()==mailuo.workbench.business.invoices.api.InvoiceFile.Status.VOIDED)
        throw new IllegalStateException("发票已有资金核销记录，不能作废");
      return false;
    }
  }
  public void checkPersonDeletion(String id){if(rows.find(eq("peopleIds",id)).projection(new Document("_id",1)).first()!=null)throw new IllegalStateException("人员仍被发票登记记录引用");}
  public void checkOrganizationDeletion(String id){if(rows.find(eq("organizationId",id)).projection(new Document("_id",1)).first()!=null)throw new IllegalStateException("部门仍有发票资料");}
}
