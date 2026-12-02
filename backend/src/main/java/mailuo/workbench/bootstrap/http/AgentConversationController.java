package mailuo.workbench.bootstrap.http;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import mailuo.workbench.ai.conversation.application.AgentConversations;
import mailuo.workbench.ai.conversation.application.PrepareTurn;
import mailuo.workbench.ai.conversation.domain.AgentConversation;
import mailuo.workbench.ai.conversation.domain.AgentConversation.Turn;
import mailuo.workbench.ai.conversation.port.out.AgentConversationStore.ConversationFull;
import mailuo.workbench.bootstrap.ops.WorkstationDirectoryWriter;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import mailuo.workbench.platform.identity.api.Identity;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/agent/conversations")
public final class AgentConversationController {
  private final AgentConversations conversations;
  private final Identity identity;
  private final WorkstationDirectoryWriter directoryWriter;
  private final mailuo.workbench.ai.conversation.application.ResourceContexts resources;
  private final PrepareTurn prepareTurn;

  public AgentConversationController(
      AgentConversations conversations, Identity identity, WorkstationDirectoryWriter directoryWriter,
      mailuo.workbench.ai.conversation.application.ResourceContexts resources, PrepareTurn prepareTurn) {
    this.conversations = conversations;
    this.identity = identity;
    this.directoryWriter = directoryWriter;
    this.resources=resources;
    this.prepareTurn=prepareTurn;
  }

  public record Title(String title) {}

  public record NewTurn(String id, String sopId, String prompt, String response, String modelId,
      List<mailuo.workbench.ai.conversation.api.ResourceContext.Ref> references, mailuo.workbench.ai.conversation.domain.ActionDraft actionDraft) {
    public NewTurn(String id,String sopId,String prompt,String response,String modelId,List<mailuo.workbench.ai.conversation.api.ResourceContext.Ref> references){this(id,sopId,prompt,response,modelId,references,null);}
    public NewTurn(String id,String sopId,String prompt,String response,String modelId){this(id,sopId,prompt,response,modelId,List.of());}
  }

  public record Summary(String id, String title, Instant createdAt, Instant updatedAt) {
    private static Summary from(AgentConversation item) {
      return new Summary(item.id(), item.title(), item.createdAt(), item.updatedAt());
    }
  }
  public record ReadView(String id,String title,Instant createdAt,Instant updatedAt,List<Turn> turns,int hiddenTurns) {}

  @GetMapping
  public List<Summary> list(HttpServletRequest request, @RequestParam(defaultValue = "false") boolean generalOnly) {
    return conversations.list(owner(request), generalOnly).stream().map(Summary::from).toList();
  }

  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  public AgentConversation create(HttpServletRequest request, @RequestBody(required = false) Title body) {
    // First creation must not race deletion of the current employee and reuse of their ID.
    return directoryWriter.call(() -> conversations.create(owner(request), body == null ? null : body.title()));
  }

  @GetMapping("/{id}")
  public ReadView get(HttpServletRequest request, @PathVariable String id) {
    var actor=identity.currentActor(BearerSessionToken.from(request.getHeader("Authorization")));
    var item=conversations.get(actor.employeeId(), id);
    var refs=item.turns().stream().flatMap(turn->turn.references().stream()).distinct().toList();
    var allowed=new java.util.HashSet<mailuo.workbench.ai.conversation.api.ResourceContext.Ref>();
    for(int i=0;i<refs.size();i+=250)allowed.addAll(resources.authorized(actor,refs.subList(i,Math.min(i+250,refs.size()))));
    var visible=item.turns().stream().map(turn->visibleTurn(turn,allowed)).filter(java.util.Objects::nonNull).toList();
    return new ReadView(item.id(),item.title(),item.createdAt(),item.updatedAt(),visible,item.turns().size()-visible.size());
  }

  static Turn visibleTurn(Turn turn,java.util.Set<mailuo.workbench.ai.conversation.api.ResourceContext.Ref> allowed) {
    if (allowed.containsAll(turn.references())) return turn;
    var parts=turn.parts().stream().filter(part->allowed.containsAll(part.references())).toList();
    if (parts.isEmpty()) return null;
    var body=parts.stream().map(Turn::response).collect(java.util.stream.Collectors.joining("\n\n"));
    var refs=parts.stream().flatMap(part->part.references().stream()).distinct().toList();
    return new Turn(turn.id(),turn.sopId(),turn.prompt(),body+"\n\n部分答复引用的资料已不可访问。",turn.modelId(),
        turn.createdAt(),refs,null,null,parts);
  }

  @PatchMapping("/{id}")
  public Summary rename(HttpServletRequest request, @PathVariable String id, @RequestBody Title body) {
    return Summary.from(conversations.rename(owner(request), id, body.title()));
  }

  @DeleteMapping("/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void delete(HttpServletRequest request, @PathVariable String id) {
    conversations.delete(owner(request), id);
  }

  @PostMapping("/{id}/turns")
  public Turn append(HttpServletRequest request, @PathVariable String id, @RequestBody NewTurn body) {
    var actor=identity.currentActor(BearerSessionToken.from(request.getHeader("Authorization")));
    if (body.actionDraft() != null && java.util.Set.of("CONTRACT_PROJECT","OFFICE_REQUEST").contains(body.actionDraft().kind())
        || body.references() != null && body.references().stream().anyMatch(ref -> ref != null
            && (mailuo.workbench.ai.conversation.application.ContractProjectRequest.RECEIPT.equals(ref.kind())
            || "BUSINESS_EVIDENCE".equals(ref.kind()) && ref.id() != null
            && (ref.id().startsWith("p/PROJECT_ACTIVITY_AMOUNT/") || ref.id().startsWith("p/CONTRACT_AMOUNT_RANK/")))))
      throw new IllegalStateException("这项业务结果须经工作站核验后保存");
    if ((body.sopId() == null && body.prompt() != null && (prepareTurn.recognizes(body.prompt()) || mailuo.workbench.ai.conversation.application.ContractRegisterQuestion.local(body.prompt()) != null))
        || (body.references() != null && body.references().stream().anyMatch(ref -> ref != null && (PrepareTurn.AMOUNT_SOURCE.equals(ref.kind()) || mailuo.workbench.ai.conversation.application.ContractRegisterQuestion.SOURCE.equals(ref.kind()) || mailuo.workbench.ai.conversation.application.DirectoryQuestion.SOURCE.equals(ref.kind())))))
      throw new IllegalStateException("这项业务查询须经工作站核验后保存");
    if(body.references()!=null&&resources.authorized(actor,body.references()).size()!=body.references().stream().distinct().count())
      throw new IllegalStateException("引用来源已不可用，请重新核对后保存");
    return conversations.append(
        actor.employeeId(), id, body.id(), body.sopId(), body.prompt(), body.response(), body.modelId(),body.references(),body.actionDraft());
  }

  @ExceptionHandler(AgentConversations.Missing.class)
  public ResponseEntity<Map<String, String>> missing() {
    return ResponseEntity.status(HttpStatus.NOT_FOUND)
        .body(Map.of("code", "CONVERSATION_NOT_FOUND", "message", "对话不存在"));
  }

  @ExceptionHandler(ConversationFull.class)
  public ResponseEntity<Map<String, String>> full() {
    return ResponseEntity.status(HttpStatus.CONFLICT)
        .body(Map.of("code", "CONVERSATION_FULL", "message", "此对话已达到存储上限，请新建对话"));
  }

  private String owner(HttpServletRequest request) {
    return identity.currentActor(BearerSessionToken.from(request.getHeader("Authorization"))).employeeId();
  }
}
