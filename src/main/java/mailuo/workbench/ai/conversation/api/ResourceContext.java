package mailuo.workbench.ai.conversation.api;
import java.time.Instant;
import java.util.List;
public final class ResourceContext {
  private ResourceContext() {}
  public record Ref(String kind,String id) {}
  public record Label(Ref reference,String title,String detail,List<String> tags,long version) {
    public Label { tags=tags==null?List.of():List.copyOf(tags); }
  }
  public record Summary(Label label,String text,List<Ref> dependencies) {
    public Summary(Label label,String text){this(label,text,List.of());}
    public Summary { dependencies=dependencies==null?List.of():List.copyOf(dependencies); }
  }
  public record Search(List<Label> items,boolean hasMore,List<String> kinds) {}
  public record Resolve(List<Ref> references) {}
  public record Bundle(List<Summary> resources,List<Ref> unavailable,Instant resolvedAt) {}
  public record SharedInput(String id,String question,String answer,List<Ref> references) {}
  public record SharedNote(String id,String projectId,String ownerId,String question,String answer,List<Ref> references,Instant recordedAt) {
    public SharedNote { references=List.copyOf(references); }
  }
}
