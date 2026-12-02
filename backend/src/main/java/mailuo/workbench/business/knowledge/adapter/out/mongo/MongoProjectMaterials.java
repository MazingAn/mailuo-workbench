package mailuo.workbench.business.knowledge.adapter.out.mongo;
import static com.mongodb.client.model.Filters.*;
import com.mongodb.client.*;
import com.mongodb.*;
import java.util.*;
import java.util.function.Predicate;
import mailuo.workbench.business.knowledge.api.ProjectMaterials.*;
import mailuo.workbench.business.knowledge.port.out.ProjectMaterialsStore;
import mailuo.workbench.platform.directory.api.DirectoryReferenceGuard;
import mailuo.workbench.platform.evidence.api.OriginalBlob;
import org.bson.Document;
import tools.jackson.databind.json.JsonMapper;
public final class MongoProjectMaterials implements ProjectMaterialsStore,DirectoryReferenceGuard {
  private final MongoCollection<Document> documents,reviews;private final JsonMapper json;
  public MongoProjectMaterials(MongoDatabase db,JsonMapper json) {
    this.json=json;
    documents=db.getCollection("project_knowledge_documents").withReadPreference(ReadPreference.primary()).withWriteConcern(WriteConcern.MAJORITY);
    reviews=db.getCollection("project_retrospectives").withReadPreference(ReadPreference.primary()).withWriteConcern(WriteConcern.MAJORITY);
    documents.createIndex(com.mongodb.client.model.Indexes.compoundIndex(com.mongodb.client.model.Indexes.ascending("projectId"),com.mongodb.client.model.Indexes.descending("uploadedAt")));
    try(var cursor=documents.find(exists("labelData",false)).iterator()) {
      while(cursor.hasNext()) {
        var doc=readStored(cursor.next()).document();
        documents.updateOne(and(eq("_id",doc.id()),exists("labelData",false)),new Document("$set",labelFields(doc)));
      }
    }
  }

  private record OriginalMetadata(String sha256, Long size) {}
  private record StoredMetadata(mailuo.workbench.business.knowledge.api.ProjectMaterials.Document document,
                                OriginalMetadata original, String sourceContractId) {}
  private Stored readStored(Document row) {
    // The archived blob descriptor is authoritative, including for uploads predating sizeBytes.
    var stored=json.readValue(row.getString("data"),StoredMetadata.class);
    var metadata=stored.original();
    OriginalBlob original=metadata==null || metadata.size()==null || metadata.sha256()==null
        ? null : new OriginalBlob(metadata.sha256(),metadata.size());
    return new Stored(stored.document().withSize(original==null ? null : original.size()),original,stored.sourceContractId());
  }
  public List<mailuo.workbench.business.knowledge.api.ProjectMaterials.Document> list(String project) {
    return documents.find(eq("projectId",project)).sort(com.mongodb.client.model.Indexes.descending("uploadedAt","_id"))
        .map(row -> readStored(row).document()).into(new ArrayList<>());
  }
  public Optional<Stored> document(String id) {
    return Optional.ofNullable(documents.find(eq("_id",id)).first()).map(this::readStored);
  }
  @Override public List<mailuo.workbench.business.knowledge.api.ProjectMaterials.Document> labels(String projectId, Set<String> ids) {
    return documents.find(and(eq("projectId", projectId), in("_id", ids))).projection(new Document("labelData", 1))
        .map(row -> json.readValue(row.getString("labelData"), mailuo.workbench.business.knowledge.api.ProjectMaterials.Document.class)).into(new ArrayList<>());
  }
  public List<mailuo.workbench.business.knowledge.api.ProjectMaterials.Document> sectionLabels(String project, List<String> sections, int limit,
      Predicate<mailuo.workbench.business.knowledge.api.ProjectMaterials.Document> visible) {
    if (sections.isEmpty()) return List.of();
    // Earlier label projections contain the section inside their serialized labelData.
    String codes = sections.stream().map(json::writeValueAsString).map(java.util.regex.Pattern::quote)
        .collect(java.util.stream.Collectors.joining("|"));
    var legacy = and(exists("section", false), regex("labelData", "\"section\"\\s*:\\s*(?:" + codes + ")"));
    return visibleLabels(and(eq("projectId",project), or(in("section",sections), legacy)), limit, visible);
  }
  private Document labelFields(mailuo.workbench.business.knowledge.api.ProjectMaterials.Document d){var label=new mailuo.workbench.business.knowledge.api.ProjectMaterials.Document(d.id(),d.projectId(),d.version(),d.filename(),d.title(),d.section(),d.summary(),"",d.tags(),null,d.uploadedBy(),d.uploadedAt(),d.sizeBytes());return new Document("labelData",json.writeValueAsString(label)).append("searchLabel",(d.title()+" "+d.filename()+" "+Objects.toString(d.summary(),"")+" "+String.join(" ",d.tags())).toLowerCase(Locale.ROOT));}
  public List<mailuo.workbench.business.knowledge.api.ProjectMaterials.Document> searchLabels(Set<String> ids, String query, int limit,
      Predicate<mailuo.workbench.business.knowledge.api.ProjectMaterials.Document> visible) {
    if (ids.isEmpty()) return List.of();
    var term = java.util.regex.Pattern.compile(java.util.regex.Pattern.quote(query.toLowerCase(Locale.ROOT)));
    return visibleLabels(and(in("projectId", ids), regex("searchLabel", term)), limit, visible);
  }
  private List<mailuo.workbench.business.knowledge.api.ProjectMaterials.Document> visibleLabels(org.bson.conversions.Bson filter, int limit,
      Predicate<mailuo.workbench.business.knowledge.api.ProjectMaterials.Document> visible) {
    var result = new ArrayList<mailuo.workbench.business.knowledge.api.ProjectMaterials.Document>();
    // Older archives also carry the authoritative tags in labelData. Stop after enough authorized matches.
    try (var rows = documents.find(filter).projection(com.mongodb.client.model.Projections.include("labelData"))
        .sort(com.mongodb.client.model.Sorts.descending("uploadedAt","_id")).batchSize(64).iterator()) {
      while (result.size() < limit && rows.hasNext()) {
        var label = json.readValue(rows.next().getString("labelData"), mailuo.workbench.business.knowledge.api.ProjectMaterials.Document.class);
        if (visible.test(label)) result.add(label);
      }
    }
    return result;
  }
  public void insert(Stored stored){var d=stored.document();var row=new Document("_id",d.id()).append("projectId",d.projectId()).append("section",d.section()).append("uploadedBy",d.uploadedBy()).append("uploadedAt",java.util.Date.from(d.uploadedAt())).append("data",json.writeValueAsString(stored));row.putAll(labelFields(d));documents.insertOne(row);}
  public Optional<Review> review(String id){return Optional.ofNullable(reviews.find(eq("_id",id)).first()).map(row->json.readValue(row.getString("data"),Review.class));}
  public boolean save(Review review,long expected){var row=new Document("_id",review.projectId()).append("version",review.version()).append("updatedBy",review.updatedBy()).append("data",json.writeValueAsString(review));if(expected>0)return reviews.replaceOne(and(eq("_id",review.projectId()),eq("version",expected)),row).getMatchedCount()==1;try{reviews.insertOne(row);return true;}catch(MongoWriteException duplicate){if(duplicate.getError().getCode()==11000)return false;throw duplicate;}}
  public void checkPersonDeletion(String id){if(documents.countDocuments(eq("uploadedBy",id))>0||reviews.countDocuments(eq("updatedBy",id))>0)throw new IllegalStateException("人员仍被项目资料或复盘引用");}
  public void checkOrganizationDeletion(String id){}
}
