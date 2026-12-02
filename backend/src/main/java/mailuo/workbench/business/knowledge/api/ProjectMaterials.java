package mailuo.workbench.business.knowledge.api;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.time.Instant;
import java.util.List;
public final class ProjectMaterials {
  private ProjectMaterials() {}
  public record Upload(String filename,String title,String section,String summary,List<String> tags,String sourceContractId,String requestId) {
    public Upload(String filename,String title,String section,String summary,List<String> tags,String sourceContractId) {
      this(filename,title,section,summary,tags,sourceContractId,null);
    }
  }
  public record Document(String id,String projectId,long version,String filename,String title,String section,String summary,
      String excerpt,List<String> tags,String extractionNote,String uploadedBy,Instant uploadedAt,
      @JsonInclude(JsonInclude.Include.NON_NULL) Long sizeBytes) {
    public Document(String id,String projectId,long version,String filename,String title,String section,String summary,
        String excerpt,List<String> tags,String extractionNote,String uploadedBy,Instant uploadedAt) {
      this(id,projectId,version,filename,title,section,summary,excerpt,tags,extractionNote,uploadedBy,uploadedAt,null);
    }
    public Document withSize(Long size) {
      return java.util.Objects.equals(size, sizeBytes) ? this : new Document(id,projectId,version,filename,title,
          section,summary,excerpt,tags,extractionNote,uploadedBy,uploadedAt,size);
    }
    public Document { tags=tags==null?List.of():List.copyOf(tags); }
    public boolean financeTagged() {
      return tags.stream().map(String::strip)
          .anyMatch(tag -> tag.equals("财务") || tag.equalsIgnoreCase("FINANCE"));
    }
  }
  public record Detail(@JsonUnwrapped Document document,
      @JsonInclude(JsonInclude.Include.NON_NULL) KnowledgeFile.SourceContract sourceContract) {}
  public record StageSource(String id, long version, String title, String summary, String excerpt) {}
  public record ReviewInput(long version,String expected,String actual,String causes,String lessons,String actions,
      List<String> documentIds,boolean published) {}
  public record Review(String projectId,long version,String expected,String actual,String causes,String lessons,String actions,
      List<String> documentIds,boolean published,String updatedBy,Instant updatedAt) {
    public Review { documentIds=documentIds==null?List.of():List.copyOf(documentIds); }
  }
}
