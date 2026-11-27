package mailuo.workbench.bootstrap.http;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import mailuo.workbench.ai.lexicon.api.Vocabulary.*;
import mailuo.workbench.ai.lexicon.application.VocabularyService;
import mailuo.workbench.platform.identity.api.Identity;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/speech/lexicon")
public final class VocabularyController {
  private final VocabularyService vocabulary;
  private final Identity identity;
  public VocabularyController(VocabularyService vocabulary,Identity identity){this.vocabulary=vocabulary;this.identity=identity;}
  public record SyncRequest(String cursor) {}
  public record Edit(Term term,long expectedVersion) {}
  public record Publish(long expectedVersion,boolean enabled) {}
  private Actor actor(HttpServletRequest request){return identity.currentActor(BearerSessionToken.from(request.getHeader("Authorization")));}
  @PostMapping("/sync") public ResponseEntity<Sync> sync(@RequestBody SyncRequest input,HttpServletRequest request){
    var result=vocabulary.sync(actor(request),input.cursor());
    var current=vocabulary.sync(actor(request),result.cursor());
    if(current.reset())return ResponseEntity.ok().header("Cache-Control","no-store").body(current);
    if(!current.upserts().isEmpty()||!current.deletions().isEmpty())return ResponseEntity.ok().header("Cache-Control","no-store").body(vocabulary.sync(actor(request),null));
    return ResponseEntity.ok().header("Cache-Control","no-store").body(result);
  }
  @GetMapping("/entries") public List<Entry> entries(HttpServletRequest request){return vocabulary.management(actor(request));}
  @PutMapping("/entries") public Entry edit(@RequestBody Edit input,HttpServletRequest request){return vocabulary.edit(actor(request),input.term(),input.expectedVersion());}
  @PostMapping("/entries/{id}/publication") public Entry publish(@PathVariable String id,@RequestBody Publish input,HttpServletRequest request){return vocabulary.publish(actor(request),id,input.expectedVersion(),input.enabled());}
}
