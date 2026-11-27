package mailuo.workbench.ai.conversation.domain;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

public record AgentConversation(
    String id, String title, Instant createdAt, Instant updatedAt, List<Turn> turns) {
  public AgentConversation {
    turns = List.copyOf(turns);
  }

  public record Turn(
      String id, String sopId, String prompt, String response, String modelId, Instant createdAt,
      List<mailuo.workbench.ai.conversation.api.ResourceContext.Ref> references) {
    public Turn { references=references==null?List.of():List.copyOf(references); }
    public Turn(String id,String sopId,String prompt,String response,String modelId,Instant createdAt){this(id,sopId,prompt,response,modelId,createdAt,List.of());}
    public boolean sameContent(Turn other) {
      return Objects.equals(sopId, other.sopId)
          && prompt.equals(other.prompt)
          && response.equals(other.response)
          && Objects.equals(modelId, other.modelId) && references.equals(other.references);
    }
  }
}
