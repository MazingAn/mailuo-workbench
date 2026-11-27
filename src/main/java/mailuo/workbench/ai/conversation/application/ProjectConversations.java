package mailuo.workbench.ai.conversation.application;
import java.time.Clock;
import java.util.*;
import mailuo.workbench.ai.conversation.api.ResourceContext.*;
import mailuo.workbench.ai.conversation.port.out.*;
import mailuo.workbench.platform.identity.api.Actor;
public final class ProjectConversations {
  private final ConversationSubjects subjects;private final ResourceContexts resources;private final ProjectConversationStore store;private final Clock clock;
  public ProjectConversations(ConversationSubjects subjects,ResourceContexts resources,ProjectConversationStore store,Clock clock){this.subjects=subjects;this.resources=resources;this.store=store;this.clock=clock;}
  private String text(String value,int limit){if(value==null||value.isBlank()||value.length()>limit||value.indexOf('\0')>=0)throw new IllegalArgumentException("共享讨论内容无效或过长");return value.strip();}
  public SharedNote share(Actor actor,String project,SharedInput input){
    subjects.requireProject(actor,project);
    if(input.id()==null||!input.id().matches("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}"))throw new IllegalArgumentException("共享记录编号无效");
    if(input.references()==null||input.references().size()>50||!input.references().contains(new Ref("PROJECT",project)))throw new IllegalArgumentException("请明确引用要共享讨论的项目");
    var context=resources.resolve(actor,input.references());
    if(!context.unavailable().isEmpty())throw new IllegalStateException("引用来源已有撤权或变化，请重新核对后共享");
    var sources=context.resources().stream().map(summary->summary.label().reference()).distinct().toList();
    var note=new SharedNote(input.id(),project,actor.employeeId(),text(input.question(),16000),text(input.answer(),16000),sources,clock.instant());
    store.append(note);return note;
  }
  public List<SharedNote> context(Actor actor,String project){
    subjects.requireProject(actor,project);var result=new ArrayList<SharedNote>();
    for(var note:store.recent(project,30)){
      if(resources.authorized(actor,note.references()).size()==note.references().stream().distinct().count())result.add(note);
      if(result.size()>=8)break;
    }
    return List.copyOf(result);
  }
}
