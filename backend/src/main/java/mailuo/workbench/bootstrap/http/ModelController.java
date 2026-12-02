package mailuo.workbench.bootstrap.http;

import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
import mailuo.workbench.ai.modelgateway.api.ModelExecution.DefaultModel;
import mailuo.workbench.ai.modelgateway.application.ModelGateway;
import mailuo.workbench.ai.modelgateway.api.ModelAccounting;
import mailuo.workbench.ai.modelgateway.api.ModelAccounting.PersonalWork;
import mailuo.workbench.ai.modelgateway.domain.ModelRoute;
import mailuo.workbench.ai.modelgateway.port.out.ModelStore;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.Identity;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

@RestController
public final class ModelController {
  private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(ModelController.class);
  private final ModelGateway gateway;
  private final Identity identity;

  public ModelController(ModelGateway gateway, Identity identity) {
    this.gateway = gateway;
    this.identity = identity;
  }

  private Actor actor(HttpServletRequest r) {
    return identity.currentActor(BearerSessionToken.from(r.getHeader("Authorization")));
  }

  @GetMapping("/api/v1/me/models")
  public List<ModelRoute> mine(HttpServletRequest r) {
    return gateway.routes(actor(r));
  }

  @GetMapping("/api/v1/me/models/default")
  public DefaultModel myDefault(HttpServletRequest r) {
    return gateway.defaultModel(actor(r));
  }

  @GetMapping("/api/v1/admin/models")
  public List<ModelRoute> routes(HttpServletRequest r) {
    return gateway.configurations(actor(r));
  }

  @GetMapping("/api/v1/admin/models/settings")
  public ModelGateway.Settings settings(HttpServletRequest r) {
    return gateway.settings(actor(r));
  }

  @PostMapping("/api/v1/admin/models/discover")
  public List<ModelGateway.Option> discover(HttpServletRequest r, @RequestBody ModelGateway.DiscoveryRequest input) {
    return gateway.discoverModels(actor(r), input);
  }

  @PostMapping("/api/v1/admin/models/subscriptions")
  public void subscribe(HttpServletRequest r, @RequestBody ModelGateway.Selection input) {
    gateway.saveSubscription(actor(r), input);
  }

  @PostMapping("/api/v1/admin/models/save")
  public void save(HttpServletRequest r, @RequestBody ModelRoute model) {
    gateway.save(actor(r), model);
  }

  public record DefaultRoute(String routeId) {}

  @GetMapping("/api/v1/admin/models/default")
  public DefaultRoute defaultRoute(HttpServletRequest r) {
    return new DefaultRoute(gateway.selectedDefault(actor(r)));
  }

  @PutMapping("/api/v1/admin/models/default")
  public void selectDefault(HttpServletRequest r, @RequestBody DefaultRoute value) {
    gateway.selectDefault(actor(r), value.routeId());
  }

  public record Person(String personId) {}

  @PostMapping("/api/v1/admin/models/allowances/list")
  public List<ModelStore.Allowance> allowances(HttpServletRequest r, @RequestBody Person body) {
    return gateway.allowances(actor(r), body.personId());
  }

  @PostMapping("/api/v1/admin/models/allowances")
  public void allow(HttpServletRequest r, @RequestBody ModelStore.Allowance allowance) {
    gateway.allow(actor(r), allowance);
  }

  public record Usage(String personId, int days) {}

  @PostMapping("/api/v1/admin/models/usage")
  public List<Map<String, Object>> usage(HttpServletRequest r, @RequestBody Usage body) {
    return gateway.usage(actor(r), body.personId(), body.days());
  }

  @GetMapping("/api/v1/me/model-usage")
  public List<Map<String, Object>> myUsage(HttpServletRequest r) {
    var actor = actor(r);
    return gateway.usage(actor, actor.employeeId(), 30);
  }

  @GetMapping("/api/v1/me/model-budget")
  public Map<String,Object> myBudget(HttpServletRequest request) {
    var actor = actor(request);
    return Map.of("administrator", actor.superAdmin(), "quotas", gateway.personalQuotas(actor),
        "usage", gateway.usage(actor, actor.employeeId(), 30));
  }

  @GetMapping("/api/v1/admin/models/company-usage")
  public ModelAccounting.Report companyUsage(HttpServletRequest r,
      @RequestParam(required=false) java.time.LocalDate from,@RequestParam(required=false) java.time.LocalDate to) {
    return gateway.companyUsage(actor(r),from,to);
  }

  @PostMapping("/api/v1/model/action-draft/completions")
  public JsonNode actionDraft(HttpServletRequest r,@RequestBody JsonNode body) {
    return personalCompletion(r,body,PersonalWork.ACTION_DRAFT);
  }
  @PostMapping("/api/v1/model/pending-interpretation/completions")
  public JsonNode pendingInterpretation(HttpServletRequest r,@RequestBody JsonNode body) {
    return personalCompletion(r,body,PersonalWork.PENDING_INTERPRETATION);
  }
  private JsonNode personalCompletion(HttpServletRequest r,JsonNode body,PersonalWork work) {
    var result = gateway.complete(actor(r),body,work);
    actor(r);
    return result;
  }

  @PostMapping("/api/v1/model/chat/completions")
  public ResponseEntity<?> complete(HttpServletRequest r, @RequestBody JsonNode request) {
    if(request.path("stream").asBoolean())return stream(r,request);
    var result = gateway.complete(actor(r), request);
    actor(r);
    return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(result);
  }
  private ResponseEntity<?> stream(HttpServletRequest request,JsonNode input){
    var owner=actor(request);var token=BearerSessionToken.from(request.getHeader("Authorization"));
    Object requestId = request.getAttribute("mailuo.contentStreamId");
    var emitter=new org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter(125_000L);
    var json=tools.jackson.databind.json.JsonMapper.builder().build();
    java.util.function.Consumer<String> send=value->{try{emitter.send(value,MediaType.TEXT_EVENT_STREAM);}catch(java.io.IOException failure){throw new IllegalStateException("对话流连接中断",failure);}};
    var task=Thread.ofVirtual().unstarted(()->{
      try{
        gateway.stream(owner,input,frame->{
          if(!owner.employeeId().equals(identity.currentActor(token).employeeId()))throw new mailuo.workbench.platform.identity.api.InvalidSessionException();
          send.accept("data: "+json.writeValueAsString(frame)+"\n\n");
        });send.accept("data: [DONE]\n\n");
      } catch (RuntimeException failure) {
        Throwable root = failure;
        while (root.getCause() != null && root.getCause() != root) root = root.getCause();
        LOG.warn("Model stream interrupted request={} failure={} cause={} sqlState={}", requestId,
            failure.getClass().getSimpleName(), root.getClass().getSimpleName(),
            root instanceof java.sql.SQLException sql ? sql.getSQLState() : null);
        try{send.accept("data: "+json.writeValueAsString(Map.of("error",Map.of("message","回复生成未完成，已收到的内容仅供参考，请重试")))+"\n\n");}catch(RuntimeException ignored){}}
      finally{emitter.complete();}
    });
    emitter.onTimeout(task::interrupt);emitter.onError(ignored->task.interrupt());task.start();
    return ResponseEntity.ok().header("Cache-Control","no-store").header("X-Accel-Buffering","no").contentType(MediaType.TEXT_EVENT_STREAM).body(emitter);
  }
}
