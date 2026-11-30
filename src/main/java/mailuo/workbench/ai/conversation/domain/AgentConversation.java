package mailuo.workbench.ai.conversation.domain;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

public record AgentConversation(
    String id, String title, Instant createdAt, Instant updatedAt, List<Turn> turns) {
  public AgentConversation {
    turns = List.copyOf(turns);
  }

  public Turn actionTurn(String turnId) {
    for (var turn : turns) {
      if (turn.id().equals(turnId)) return turn;
      for (var part : turn.parts()) if (part.id().equals(turnId)) return part;
    }
    return null;
  }

  public record Turn(
      String id, String sopId, String prompt, String response, String modelId, Instant createdAt,
      List<mailuo.workbench.ai.conversation.api.ResourceContext.Ref> references, ActionDraft actionDraft,
      String awaitingCapability, List<Turn> parts, boolean inputClosed) {
    public Turn {
      references=references==null?List.of():List.copyOf(references);
      parts=parts==null?List.of():List.copyOf(parts);
    }
    public Turn(String id,String sopId,String prompt,String response,String modelId,Instant createdAt,
        List<mailuo.workbench.ai.conversation.api.ResourceContext.Ref> references,ActionDraft actionDraft,String awaitingCapability,List<Turn> parts) {
      this(id,sopId,prompt,response,modelId,createdAt,references,actionDraft,awaitingCapability,parts,false);
    }
    public Turn(String id,String sopId,String prompt,String response,String modelId,Instant createdAt,
        List<mailuo.workbench.ai.conversation.api.ResourceContext.Ref> references,ActionDraft actionDraft,String awaitingCapability) {
      this(id,sopId,prompt,response,modelId,createdAt,references,actionDraft,awaitingCapability,List.of());
    }
    public Turn(String id,String sopId,String prompt,String response,String modelId,Instant createdAt){this(id,sopId,prompt,response,modelId,createdAt,List.of());}
    public Turn(String id,String sopId,String prompt,String response,String modelId,Instant createdAt,List<mailuo.workbench.ai.conversation.api.ResourceContext.Ref> references){this(id,sopId,prompt,response,modelId,createdAt,references,null);}
    public Turn(String id,String sopId,String prompt,String response,String modelId,Instant createdAt,
        List<mailuo.workbench.ai.conversation.api.ResourceContext.Ref> references,ActionDraft actionDraft) {
      this(id,sopId,prompt,response,modelId,createdAt,references,actionDraft,null);
    }
    public boolean sameContent(Turn other) {
      return Objects.equals(sopId, other.sopId)
          && prompt.equals(other.prompt)
          && response.equals(other.response)
          && Objects.equals(modelId, other.modelId) && references.equals(other.references)
          && parts.size() == other.parts.size() && java.util.stream.IntStream.range(0,parts.size()).allMatch(i->parts.get(i).sameContent(other.parts.get(i)) && parts.get(i).id().equals(other.parts.get(i).id()))
          && Objects.equals(actionDraft, other.actionDraft) && Objects.equals(awaitingCapability, other.awaitingCapability)
          && inputClosed == other.inputClosed;
    }
  }
}
