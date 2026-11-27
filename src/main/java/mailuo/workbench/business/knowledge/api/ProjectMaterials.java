package mailuo.workbench.business.knowledge.api;
import java.time.Instant;
import java.util.List;
public final class ProjectMaterials {
  private ProjectMaterials() {}
  public record Upload(String filename,String title,String section,String summary,List<String> tags) {}
  public record Document(String id,String projectId,long version,String filename,String title,String section,String summary,
      String excerpt,List<String> tags,String extractionNote,String uploadedBy,Instant uploadedAt) {
    public Document { tags=tags==null?List.of():List.copyOf(tags); }
  }
  public record ReviewInput(long version,String expected,String actual,String causes,String lessons,String actions,
      List<String> documentIds,boolean published) {}
  public record Review(String projectId,long version,String expected,String actual,String causes,String lessons,String actions,
      List<String> documentIds,boolean published,String updatedBy,Instant updatedAt) {
    public Review { documentIds=documentIds==null?List.of():List.copyOf(documentIds); }
  }
}
