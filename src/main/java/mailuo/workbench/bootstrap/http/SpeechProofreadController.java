package mailuo.workbench.bootstrap.http;

import jakarta.servlet.http.HttpServletRequest;
import mailuo.workbench.ai.modelgateway.api.ModelExecution;
import mailuo.workbench.ai.transcription.application.SpeechProofreading;
import mailuo.workbench.platform.identity.api.Identity;
import mailuo.workbench.platform.identity.api.InvalidSessionException;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.context.request.async.WebAsyncTask;

@RestController
@RequestMapping("/api/v1/speech/proofread")
public final class SpeechProofreadController {
  private final Identity identity;
  private final SpeechProofreading proofreading;
  private final org.springframework.core.task.VirtualThreadTaskExecutor tasks = new org.springframework.core.task.VirtualThreadTaskExecutor("speech-proofread-");
  @org.springframework.beans.factory.annotation.Autowired
  public SpeechProofreadController(Identity identity,SpeechProofreading proofreading){this.identity=identity;this.proofreading=proofreading;}
  public SpeechProofreadController(Identity identity, ModelExecution models) {this(identity,new SpeechProofreading(models));}
  public record Input(String text,String context) {
    public Input(String text){this(text,null);}
    @Override public String toString() { return "SpeechProofreadInput"; }
  }
  @PostMapping public WebAsyncTask<ResponseEntity<SpeechProofreading.Result>> proofread(HttpServletRequest request, @RequestBody Input input) {
    var token = BearerSessionToken.from(request.getHeader("Authorization"));
    var actor = identity.currentActor(token);
    return new WebAsyncTask<>(95_000L, tasks, () -> {
      if (!actor.employeeId().equals(identity.currentActor(token).employeeId())) throw new InvalidSessionException();
      var result = proofreading.proofread(actor, input.text(),input.context());
      if (!actor.employeeId().equals(identity.currentActor(token).employeeId())) throw new InvalidSessionException();
      return ResponseEntity.ok().header("Cache-Control", "no-store").body(result);
    });
  }
}
