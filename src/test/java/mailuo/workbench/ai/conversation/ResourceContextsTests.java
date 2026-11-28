package mailuo.workbench.ai.conversation;
import static org.junit.jupiter.api.Assertions.*;
import java.time.*;
import java.util.*;
import mailuo.workbench.ai.conversation.api.ResourceContext.*;
import mailuo.workbench.ai.conversation.application.*;
import mailuo.workbench.ai.conversation.port.out.*;
import mailuo.workbench.ai.conversation.api.ConversationOrganization.*;
import mailuo.workbench.platform.identity.api.*;
import org.junit.jupiter.api.Test;

class ResourceContextsTests {
  final Actor actor=new Actor("alice");
  final Clock clock=Clock.fixed(Instant.parse("2026-11-26T00:00:00Z"),ZoneOffset.UTC);
  final Ref project=new Ref("PROJECT","p"),contract=new Ref("CONTRACT","c");
  boolean readable=true;
  ResourceProvider provider(String kind){return new ResourceProvider(){
    public String kind(){return kind;}
    public List<Label> search(Actor a,String q,int limit){return List.of(label(kind,"p"));}
    public Summary resolve(Actor a,String id){if(kind.equals("CONTRACT")&&!readable)throw new AgentConversations.Missing();return new Summary(label(kind,id),"保密原文".repeat(2000),kind.equals("PROJECT")?List.of(contract):List.of(project));}
  };}
  Label label(String kind,String id){return new Label(new Ref(kind,id),"项目标签","分类",List.of("标签"),1);}
  ResourceContexts resources(){return new ResourceContexts(List.of(provider("PROJECT"),provider("CONTRACT")),clock);}
  @Test void searchExposesOnlyLabelsAndResolveBoundsCyclicDependencies(){
    var resources=resources();var search=resources.search(actor,"",null,1);
    assertEquals(1,search.items().size());assertTrue(search.hasMore());
    var bundle=resources.resolve(actor,List.of(project,project));assertEquals(2,bundle.resources().size());
    assertTrue(bundle.resources().stream().allMatch(s->s.text().length()<6100&&s.text().contains("节选")));
  }
  @Test void unavailableDependencyIsExplicitAndAuthorizationRechecksRevocation(){
    var resources=resources();assertEquals(2,resources.authorized(actor,List.of(project,contract)).size());readable=false;
    assertEquals(List.of(contract),resources.resolve(actor,List.of(project)).unavailable());
    assertEquals(List.of(project),resources.authorized(actor,List.of(project,contract)));
    assertTrue(resources.labels(actor,List.of(contract)).isEmpty());
  }
  @Test void malformedAndOversizedRequestsFailWithoutProviderAccess(){
    var resources=resources();assertThrows(IllegalArgumentException.class,()->resources.resolve(actor,List.of(new Ref("MISSING","x"))));
    assertThrows(IllegalArgumentException.class,()->resources.resolve(actor,Collections.nCopies(51,project)));
    assertThrows(IllegalArgumentException.class,()->resources.search(actor,"x".repeat(201),null,10));
    assertThrows(IllegalArgumentException.class,()->new ResourceContexts(List.of(provider("PROJECT"),provider("PROJECT")),clock));
  }
  @Test void sharedNotesRequireExplicitProjectAndKeepExpandedSourceRights(){
    var notes=new ArrayList<SharedNote>();
    var subjects=new ConversationSubjects(){public void requireProject(Actor a,String id){}public Kind availableKind(Actor a,Kind k,String id){return k;}public Subject describeFollowUp(Actor a,String id){throw new UnsupportedOperationException();}public List<Subject> owned(Actor a){return List.of();}};
    var store=new ProjectConversationStore(){public void append(SharedNote note){notes.add(note);}public List<SharedNote> recent(String id,int limit){return List.copyOf(notes);}};
    var service=new ProjectConversations(subjects,resources(),store,clock);
    assertThrows(IllegalArgumentException.class,()->service.share(actor,"p",new SharedInput(UUID.randomUUID().toString(),"问题","答复",List.of(contract))));
    var shared=service.share(actor,"p",new SharedInput(UUID.randomUUID().toString(),"问题","答复",List.of(project)));
    assertEquals(Set.of(project,contract),new HashSet<>(shared.references()));assertEquals(1,service.context(actor,"p").size());
    readable=false;assertTrue(service.context(actor,"p").isEmpty());
    assertThrows(IllegalStateException.class,()->service.share(actor,"p",new SharedInput(UUID.randomUUID().toString(),"问题","答复",List.of(project))));
  }
}
