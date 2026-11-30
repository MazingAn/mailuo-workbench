package mailuo.workbench.bootstrap.http;

import java.util.function.BiFunction;
import java.util.function.Supplier;
import mailuo.workbench.ai.conversation.application.DesktopIntents.Completion;
import mailuo.workbench.ai.conversation.application.TurnIntent;
import mailuo.workbench.ai.modelgateway.api.ModelExecution;
import mailuo.workbench.ai.modelgateway.api.ModelAccounting.PersonalWork;
import mailuo.workbench.ai.modelgateway.application.ModelGateway;
import mailuo.workbench.platform.identity.api.Actor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** DSH can call the metered intent gateway only with the exact workstation-issued message pair. */
final class IntentCompletionGateway {
  private static final JsonMapper JSON = JsonMapper.builder().build();
  private final ModelGateway models;
  private final PersonalWork work;
  IntentCompletionGateway(ModelGateway models) { this(models,PersonalWork.GENERAL_INTENT); }
  IntentCompletionGateway(ModelGateway models, PersonalWork work) { this.models = models; this.work = work; }

  JsonNode complete(Actor actor, JsonNode body, BiFunction<TurnIntent.InferenceRequest, Supplier<Completion>, Completion> authorizedCall) {
    var messages = body.path("messages");
    if (!body.path("model").isString() || !body.path("max_tokens").isIntegralNumber() || !body.path("max_tokens").canConvertToInt()
        || !messages.isArray() || messages.size() != 2 || !body.isObject() || body.size() != 3
        || !"system".equals(messages.get(0).path("role").asString("")) || !"user".equals(messages.get(1).path("role").asString(""))
        || !messages.get(0).path("content").isString() || !messages.get(1).path("content").isString())
      throw new IllegalArgumentException("意图推断需要本轮指定的系统与用户消息");
    var challenge = new TurnIntent.InferenceRequest(body.get("model").asString(), messages.get(0).get("content").asString(),
        messages.get(1).get("content").asString(), body.get("max_tokens").asInt());
    try {
      if (!models.defaultModel(actor).id().equals(challenge.modelId())) throw new TurnIntent.InferenceChanged();
    } catch (ModelExecution.Blocked blocked) { throw modelFailure(blocked); }
    var reply = authorizedCall.apply(challenge, () -> {
      try {
        var result = models.completeIntent(actor, body, work);
        var choices = result.path("choices");
        var choice = choices.isArray() && choices.size() == 1 ? choices.get(0) : JSON.createObjectNode();
        // Only the assistant text, terminal condition and metering receipt are needed for the desktop planning loop.
        var safe = JSON.createObjectNode();
        for (var key : java.util.List.of("id", "model", "object", "usage")) if (result.has(key)) safe.set(key, result.get(key));
        var projected = safe.putArray("choices");
        for (var row : choices) {
          var out = projected.addObject();
          for (var key : java.util.List.of("index", "finish_reason")) if (row.has(key)) out.set(key, row.get(key));
          var message = out.putObject("message").put("role", "assistant");
          if (row.path("message").path("content").isString()) message.set("content", row.path("message").get("content"));
        }
        return new Completion(JSON.writeValueAsString(safe), choice.path("message").path("content").asString(null),
            choice.path("finish_reason").asString(null));
      } catch (ModelExecution.Blocked blocked) { throw modelFailure(blocked); }
    });
    return JSON.readTree(reply.json());
  }

  static TurnIntent.Unavailable modelFailure(ModelExecution.Blocked blocked) {
    return new TurnIntent.Unavailable(switch (blocked.reason()) {
      case NO_DEFAULT -> TurnIntent.Failure.NO_DEFAULT;
      case NOT_AUTHORIZED -> TurnIntent.Failure.NOT_AUTHORIZED;
      case DAILY_QUOTA -> TurnIntent.Failure.DAILY_QUOTA;
    });
  }

}
