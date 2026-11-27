package mailuo.workbench.business.knowledge.port.out;
import java.util.*;
import mailuo.workbench.business.knowledge.api.ProjectMaterials.*;
import mailuo.workbench.platform.evidence.api.OriginalBlob;
public interface ProjectMaterialsStore {
  record Stored(Document document,OriginalBlob original) {}
  List<Document> list(String projectId);
  default List<Document> searchLabels(Set<String> projectIds,String query,int limit){return projectIds.stream().flatMap(id->list(id).stream()).filter(doc->(doc.title()+" "+doc.filename()+" "+doc.summary()+" "+String.join(" ",doc.tags())).toLowerCase(Locale.ROOT).contains(query.toLowerCase(Locale.ROOT))).limit(limit).toList();}
  Optional<Stored> document(String id);
  void insert(Stored document);
  Optional<Review> review(String projectId);
  boolean save(Review review,long expected);
}
