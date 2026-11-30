package mailuo.workbench.bootstrap.http;
import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
import mailuo.workbench.ai.conversation.api.ResourceContext.*;
import mailuo.workbench.ai.conversation.application.*;
import mailuo.workbench.platform.identity.api.*;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import org.springframework.web.bind.annotation.*;
@RestController
@RequestMapping("/api/v1/agent/resources")
public final class ResourceContextController {
  private final Identity identity;private final ResourceContexts resources;private final ProjectConversations projects;
  public ResourceContextController(Identity identity,ResourceContexts resources,ProjectConversations projects){this.identity=identity;this.resources=resources;this.projects=projects;}
  private Actor actor(HttpServletRequest r){return identity.currentActor(BearerSessionToken.from(r.getHeader("Authorization")));}
  @GetMapping public Search search(HttpServletRequest r,@RequestParam(defaultValue="")String q,@RequestParam(required=false)String kind,@RequestParam(defaultValue="20")int limit){return resources.search(actor(r),q,kind,limit);}
  @PostMapping("/resolve")public Map<String,Object> resolve(HttpServletRequest r,@RequestBody Resolve input){
    var actor=actor(r);var bundle=resources.resolve(actor,input.references());var shared=new LinkedHashMap<String,List<Map<String,Object>>>();
    for(var source:bundle.resources())if(source.label().reference().kind().equals("PROJECT"))shared.put(source.label().reference().id(),projects.context(actor,source.label().reference().id()).stream().map(note->Map.<String,Object>of("question",excerpt(note.question(),400),"answer",excerpt(note.answer(),1200),"recordedAt",note.recordedAt(),"note","历史共享讨论，不能替代当前业务事实")).toList());
    return Map.of("resources",bundle.resources(),"unavailable",bundle.unavailable(),"resolvedAt",bundle.resolvedAt(),"projectDiscussions",shared);
  }
  private String excerpt(String text,int limit){return text.length()<=limit?text:text.substring(0,limit)+"（节选）";}
  @PostMapping("/authorize")public List<Ref> authorize(HttpServletRequest r,@RequestBody Resolve input){return resources.authorized(actor(r),input.references());}
  @PostMapping("/labels")public List<Label> labels(HttpServletRequest r,@RequestBody Resolve input){return resources.labels(actor(r),input.references());}
  @PostMapping("/projects/{id}/discussion")public SharedNote share(HttpServletRequest r,@PathVariable String id,@RequestBody SharedInput input){return projects.share(actor(r),id,input);}
  @GetMapping("/projects/{id}/discussion")public List<SharedNote> discussion(HttpServletRequest r,@PathVariable String id){return projects.context(actor(r),id);}
}
