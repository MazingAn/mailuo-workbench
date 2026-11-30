package mailuo.workbench.ai.conversation.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.BiFunction;
import mailuo.workbench.ai.conversation.application.TurnIntent.Failure;
import mailuo.workbench.ai.conversation.application.TurnIntent.InferenceRequest;

/** Desktop owns the inference call. Java retains the exact challenge and gateway reply for validation and retry. */
public final class DesktopIntents<I,T> {
  private static final int MAX_ATTEMPTS = 2;
  public record Inference(int attempt, String modelId, String system, String user, int maxTokens) {}
  public record Submission(int attempt, String content, String finishReason, Failure failure) {}
  public record Completion(String json, String content, String finishReason) {}

  private final class Attempt {
    final InferenceRequest request;
    Completion completion;
    Failure gatewayFailure;
    Failure deliveryFailure;
    Submission submitted;
    T result;
    Attempt(InferenceRequest request) { this.request = request; }
  }

  final class Session {
    final UUID id = UUID.randomUUID();
    final String owner;
    final String scopeKey;
    final I input;
    final Instant deadline;
    final List<Attempt> attempts = new ArrayList<>(2);
    Session(String owner, String scopeKey, I input) {
      this.owner = owner;
      this.scopeKey = scopeKey;
      this.input = input;
      deadline = clock.instant().plusSeconds(25);
    }

    T plan(Function<TurnIntent.Exchange, T> planning) {
      // Rebuild authorized arguments on resume. Cached replies may only serve the exact same model and prompt.
      class Replay implements TurnIntent.Exchange {
        int cursor;
        boolean reviewed;
        @Override public void requireReviewed() {
          if (!reviewed) throw new TurnIntent.Unavailable(Failure.INVALID_PLAN);
        }
        @Override public boolean hasRemainingAttempt() { return cursor < MAX_ATTEMPTS; }
        @Override public UUID negotiationId() { return id; }
        @Override public boolean recordsAttempt(int attempt) {
          return attempt == attempts.size() && attempts.getLast().submitted != null;
        }
        @Override public String complete(InferenceRequest request) {
          int index = cursor++;
          if (index == attempts.size()) {
            if (!clock.instant().isBefore(deadline)) throw new TurnIntent.Unavailable(Failure.TIMEOUT);
            if (index >= MAX_ATTEMPTS) throw new TurnIntent.InvalidProposal();
            throw new TurnIntent.InferenceRequired(request);
          }
          var previous = attempts.get(index);
          if (!previous.request.equals(request) || previous.submitted == null) throw new TurnIntent.InferenceChanged();
          if (previous.deliveryFailure != null) throw new TurnIntent.Unavailable(previous.deliveryFailure);
          reviewed |= "stop".equals(previous.completion.finishReason()) && previous.completion.content() != null
              && !previous.completion.content().isBlank();
          return previous.completion.json();
        }
      }
      var replay = new Replay();
      try {
        var plan = planning.apply(replay);
        if (replay.cursor < attempts.size()) throw new TurnIntent.InferenceChanged();
        return plan;
      } catch (TurnIntent.InferenceRequired required) {
        var request = required.request();
        attempts.add(new Attempt(request));
        return challenge.apply(id, new Inference(attempts.size(), request.modelId(), request.system(), request.user(), request.maxTokens()));
      }
    }

    private Attempt attempt(int index) {
      if (index < 1 || index > attempts.size()) throw new TurnIntent.InferenceChanged();
      return attempts.get(index - 1);
    }

    synchronized Completion complete(int index, InferenceRequest request, Supplier<Completion> gateway) {
      var step = attempt(index);
      if (!step.request.equals(request)) throw new TurnIntent.InferenceChanged();
      if (step.completion != null) return step.completion;
      if (step.gatewayFailure != null) throw new TurnIntent.Unavailable(step.gatewayFailure);
      if (step.submitted != null) throw new TurnIntent.InferenceChanged();
      long nanos = Duration.between(clock.instant(), deadline).toNanos();
      if (nanos <= 0) throw new TurnIntent.Unavailable(Failure.TIMEOUT);
      var call = new FutureTask<>(gateway::get);
      Thread.startVirtualThread(call);
      try {
        step.completion = call.get(nanos, TimeUnit.NANOSECONDS);
        return step.completion;
      } catch (ExecutionException failed) {
        step.gatewayFailure = failed.getCause() instanceof TurnIntent.Unavailable unavailable ? unavailable.reason() : Failure.UNAVAILABLE;
      } catch (TimeoutException timeout) {
        call.cancel(true);
        step.gatewayFailure = Failure.TIMEOUT;
      } catch (InterruptedException interrupted) {
        call.cancel(true);
        Thread.currentThread().interrupt();
        step.gatewayFailure = Failure.INTERRUPTED;
      }
      throw new TurnIntent.Unavailable(step.gatewayFailure);
    }

    synchronized T resume(Submission submission, Function<TurnIntent.Exchange, T> planning) {
      var step = attempt(submission.attempt());
      if (step.submitted != null) {
        if (!step.submitted.equals(submission)) throw new TurnIntent.InferenceChanged();
        if (step.result != null) return step.result;
      }
      if (submission.failure() != null) {
        if (submission.content() != null || submission.finishReason() != null || step.completion != null
            || submission.failure() == Failure.INVALID_CONTEXT || submission.failure() == Failure.INVALID_PLAN
            || step.gatewayFailure != null && step.gatewayFailure != submission.failure())
          throw new IllegalArgumentException("推断失败状态与本次模型请求不符");
      } else if (step.completion == null || !Objects.equals(submission.content(), step.completion.content())
          || !Objects.equals(submission.finishReason(), step.completion.finishReason())) {
        throw new IllegalArgumentException("意图结果与本次公司网关返回不符");
      }
      if (step.submitted == null) step.deliveryFailure = clock.instant().isBefore(deadline) ? submission.failure() : Failure.TIMEOUT;
      step.submitted = submission;
      step.result = plan(planning);
      return step.result;
    }
  }

  private final Clock clock;
  private final BiFunction<UUID, Inference, T> challenge;
  private final Map<UUID, Session> sessions = new HashMap<>();
  DesktopIntents(Clock clock, BiFunction<UUID, Inference, T> challenge) { this.clock = clock; this.challenge = challenge; }

  T start(String owner, String scopeKey, I input, Function<TurnIntent.Exchange, T> planning) {
    var session = new Session(owner, scopeKey, input);
    var result = session.plan(planning);
    if (!session.attempts.isEmpty()) synchronized (sessions) {
      var now = clock.instant();
      sessions.values().removeIf(s -> s.deadline.plusSeconds(95).isBefore(now));
      if (sessions.size() >= 512) throw new IllegalStateException("当前意图分析较多，请稍后再试");
      sessions.put(session.id, session);
    }
    return result;
  }

  Session get(String owner, String chat, UUID id) {
    synchronized (sessions) {
      var session = sessions.get(id);
      if (session == null || !session.owner.equals(owner) || !session.scopeKey.equals(chat)
          || !clock.instant().isBefore(session.deadline.plusSeconds(95))) throw new TurnIntent.InferenceChanged();
      return session;
    }
  }
}
