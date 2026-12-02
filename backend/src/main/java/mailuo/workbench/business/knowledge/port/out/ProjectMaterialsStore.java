package mailuo.workbench.business.knowledge.port.out;
import java.util.*;
import java.util.function.Predicate;
import mailuo.workbench.business.knowledge.api.ProjectMaterials.*;
import mailuo.workbench.platform.evidence.api.OriginalBlob;
public interface ProjectMaterialsStore {
  record Stored(Document document,OriginalBlob original,String sourceContractId) {}
  List<Document> list(String projectId);
  default List<Document> labels(String projectId, Set<String> ids) {
    return list(projectId).stream().filter(doc -> ids.contains(doc.id())).toList();
  }
  default List<Document> searchLabels(Set<String> projectIds,String query,int limit,Predicate<Document> visible){return projectIds.stream().flatMap(id->list(id).stream()).filter(visible).filter(doc->(doc.title()+" "+doc.filename()+" "+doc.summary()+" "+String.join(" ",doc.tags())).toLowerCase(Locale.ROOT).contains(query.toLowerCase(Locale.ROOT))).limit(limit).toList();}
  default List<Document> sectionLabels(String project, List<String> sections, int limit, Predicate<Document> visible) {
    return list(project).stream().filter(visible).filter(d -> sections.contains(d.section())).limit(limit).toList();
  }
  Optional<Stored> document(String id);
  void insert(Stored document);
  Optional<Review> review(String projectId);
  boolean save(Review review,long expected);
}
