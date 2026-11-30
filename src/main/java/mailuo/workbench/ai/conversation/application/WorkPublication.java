package mailuo.workbench.ai.conversation.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.*;
import mailuo.workbench.ai.conversation.api.ResourceContext.Ref;
import mailuo.workbench.ai.conversation.domain.ActionDraft;
import mailuo.workbench.ai.conversation.domain.AgentConversation.Turn;
import mailuo.workbench.platform.identity.api.Actor;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

/** Publishes one employee message and its independently verified results in one store operation. */
public final class WorkPublication {
  public record Input(int index,String response,String modelId,List<Ref> references,ActionDraft actionDraft,
                      Boolean failed,Integer failureStatus,List<ContractCustomer.Suggestion> suggestions,Boolean available,Boolean overflow) {
    // Desktop sends only the fields belonging to its result variant (answer, failure, or lookup).
    public Input {
      failed=Boolean.TRUE.equals(failed);
      available=Boolean.TRUE.equals(available);
      overflow=Boolean.TRUE.equals(overflow);
    }
  }
  private record Outcome(String text,List<Ref> refs,ActionDraft draft,String model,String status) {}
  private static final JsonMapper JSON = JsonMapper.builder().build();
  private final FinalizeTurn verifier;
  private final TurnPlanner planner;
  private final AgentConversations store;
  private final Clock clock;
  WorkPublication(FinalizeTurn verifier, TurnPlanner planner, AgentConversations store, Clock clock) {
    this.verifier=verifier; this.planner=planner; this.store=store; this.clock=clock;
  }

  Turn publish(Actor actor,String chat,UUID id,String prompt,TurnPlanner.Route batch,List<Input> inputs,int protocol,String precedingTurnId) {
    var items=batch.work();
    var supplied=new HashMap<Integer,Input>();
    for (var input : inputs) {
      if (input==null || input.index()<0 || input.index()>=items.size() || protocol<5
          || items.get(input.index()).route().mode()==TurnPlanner.Mode.PUBLISH || supplied.put(input.index(),input)!=null)
        throw new IllegalArgumentException("分项结果与工作站计划不符");
    }
    var parts=new ArrayList<Turn>();
    var outcomes=new ArrayList<Outcome>();
    for (int i=0;i<items.size();i++) {
      var work=items.get(i);
      Outcome result;
      try { result=resolve(actor,work.route(),supplied.get(i)); }
      catch (mailuo.workbench.platform.identity.api.AccessDenied denied) { result=issue("当前账号没有读取或办理这一项的权限。","DENIED"); }
      catch (AgentConversations.Missing missing) { result=issue("该项业务依据已经变化，请重新核对。","UNAVAILABLE"); }
      catch (IllegalArgumentException invalid) {
        result=issue("这一项的工具结果与办理计划不符，未采用该结果。请重新核对本项。","UNAVAILABLE");
      }
      catch (RuntimeException failure) {
        LoggerFactory.getLogger(WorkPublication.class).warn("Capability publication failed: {} ({})",work.route().operation(),failure.getClass().getSimpleName());
        result=issue("本项业务服务暂时无法核对结果，请稍后重试。","UNAVAILABLE");
      }
      outcomes.add(result);
      String child=UUID.nameUUIDFromBytes((id+"/"+i).getBytes(StandardCharsets.UTF_8)).toString();
      parts.add(new Turn(child,null,work.clause(),result.text(),result.model(),clock.instant().truncatedTo(java.time.temporal.ChronoUnit.MILLIS),
          result.refs(),result.draft(),work.route().candidate()==null ? null : work.route().candidate().awaitingCapability()));
    }
    var refs=parts.stream().flatMap(turn->turn.references().stream()).distinct().toList();
    var lines=new ArrayList<String>();
    for (int i=0;i<parts.size();i++) {
      var part=parts.get(i);
      boolean singleLine=batch.candidate().singleLine();
      String response=singleLine ? part.response().replaceAll("\\s*\\R\\s*"," ") : part.response();
      if (!List.of("DONE","GENERATED","AWAITING_CONFIRMATION").contains(outcomes.get(i).status())) {
        String clause=part.prompt().strip().replaceAll("[\\r\\n]+"," ").replaceAll("[<>*_`\\[\\]]"," ");
        response="关于「"+clause+"」"+(singleLine?" ":"\n")+response;
      }
      lines.add(response);
    }
    var saved=store.appendWork(actor.employeeId(),chat,id.toString(),null,prompt,String.join(batch.candidate().singleLine()?" ":"\n\n",lines),null,refs,null,null,parts,precedingTurnId);
    for (int i=0;i<items.size();i++) log(prompt,id,i,items.get(i).route(),outcomes.get(i).status(),parts.get(i).references());
    return saved;
  }

  private Outcome resolve(Actor actor,TurnPlanner.Route route,Input input) {
    if (route.mode()==TurnPlanner.Mode.GROUND) {
      var suggestions=input==null || input.suggestions()==null ? List.<ContractCustomer.Suggestion>of() : input.suggestions();
      if (suggestions.size()>12 || suggestions.stream().anyMatch(Objects::isNull)) throw new IllegalArgumentException("客户候选数量无效");
      route=planner.matchCustomer(actor,route.lookup(),suggestions,input!=null && input.available(),input!=null && input.overflow());
    }
    if (route.mode()==TurnPlanner.Mode.PUBLISH) {
      var value=verifier.verifyPart(actor,route.candidate());
      var draft=value.references().containsAll(route.candidate().sources()) ? route.candidate().draft() : null;
      String state=value.issue()==null ? status(route,value.references(),draft) : value.issue();
      return new Outcome(value.text(),value.references(),draft,null,state);
    }
    if (input!=null && input.failed() && Integer.valueOf(403).equals(input.failureStatus())) return issue("当前账号没有调用本项工作台工具的权限。","DENIED");
    if (input==null || input.failed()) return issue("这一项的工作台工具当前无法完成，请单独重试。","UNAVAILABLE");
    if (input.response()==null || input.response().isBlank() || input.response().length()>32000 || input.modelId()==null
        || input.modelId().isBlank() || input.modelId().length()>256 || input.references()==null || input.references().size()>50)
      throw new IllegalArgumentException("工作台分项答复无效");
    var refs=input.references().stream().distinct().toList();
    if (!verifier.authorized(actor,refs) || !refs.containsAll(route.evidence()) || !refs.containsAll(route.references()))
      return issue("该项业务依据已变化，请重新核对。","UNAVAILABLE");
    if (!route.relationEvidence().isEmpty()) {
      if (!verifier.authorized(actor,route.relationEvidence())) return issue("档案间的登记关系已经变化，请重新核对。","UNAVAILABLE");
      refs=java.util.stream.Stream.concat(refs.stream(),route.relationEvidence().stream()).distinct().toList();
    }
    if (route.capability()==TurnIntent.Capability.INTERVIEW || route.capability()==TurnIntent.Capability.NOTE) {
      var draft=input.actionDraft();
      if (draft==null) return new Outcome("还缺少生成办理卡的对象或内容，请补充后再确认。",refs,null,input.modelId(),"NEEDS_INPUT");
      String kind=route.capability()==TurnIntent.Capability.INTERVIEW ? "CRM_INTERVIEW" : "PROJECT_NOTE";
      if (!kind.equals(draft.kind())) throw new IllegalArgumentException("办理卡类型与本项计划不符");
      draft.checkSources(refs);
      return new Outcome("已生成办理卡，请核对后确认。",refs,draft,input.modelId(),"AWAITING_CONFIRMATION");
    }
    if (input.actionDraft()!=null) throw new IllegalArgumentException("查询不能附加办理卡");
    String resultStatus=refs.isEmpty() && route.capability()==TurnIntent.Capability.PERSON ? "NEEDS_INPUT"
        : refs.isEmpty() ? "GENERATED" : "DONE";
    return new Outcome(input.response(),refs,null,input.modelId(),resultStatus);
  }

  private static Outcome issue(String message,String state) { return new Outcome(message,List.of(),null,null,state); }
  static String status(TurnPlanner.Route route,List<Ref> refs,ActionDraft draft) {
    if (route.outcome()!=null) return route.outcome().name();
    if (draft!=null) return "AWAITING_CONFIRMATION";
    if (route.capability()==TurnIntent.Capability.UNSUPPORTED || route.capability()==TurnIntent.Capability.ACTION) return "UNSUPPORTED";
    return refs.isEmpty() ? "NEEDS_INPUT" : "DONE";
  }

  static void log(String prompt,UUID turn,int index,TurnPlanner.Route route,String status,List<Ref> refs) {
    try {
      var hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(prompt.getBytes(StandardCharsets.UTF_8)));
      var event=JSON.createObjectNode().put("inputSha256",hash).put("turnId",turn==null?null:turn.toString())
          .put("index",index).put("capability",route.operation()).put("strategy",route.strategy().name()).put("status",status)
          .put("sourceCount",refs.size());
      event.set("sourceKinds",JSON.valueToTree(refs.stream().map(Ref::kind).distinct().toList()));
      LoggerFactory.getLogger(WorkPublication.class).info("MAILUO_WORK_ITEM {}",event);
    } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
  }
}
