package mailuo.workbench.ai.conversation.application;

import static org.junit.jupiter.api.Assertions.*;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import mailuo.workbench.ai.conversation.api.ResourceContext.*;
import mailuo.workbench.ai.conversation.port.out.ResourceProvider;
import mailuo.workbench.platform.identity.api.Actor;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ContextTargetsTests {
  @org.junit.jupiter.api.Test
  void anUnresolvedBusinessLookupClosesTheEarlierSubjectWhileAnAsidePreservesIt() {
    var sources = List.of(new Ref("PROJECT", "verified"));
    var now = java.time.Instant.EPOCH;
    var found = new mailuo.workbench.ai.conversation.domain.AgentConversation.Turn("found",null,"p","r",null,now,sources);
    var aside = new mailuo.workbench.ai.conversation.domain.AgentConversation.Turn("aside",null,"p","r","model",now);
    var unresolved = new mailuo.workbench.ai.conversation.domain.AgentConversation.Turn("question",null,"p","r",null,now);
    assertEquals(sources, ContextTargets.history(List.of(found,aside)));
    assertEquals(List.of(), ContextTargets.history(List.of(found,unresolved,aside)));
  }

  @ParameterizedTest @ValueSource(strings={"PROJECT","CONTRACT","CUSTOMER"})
  void recordsAreBoundUsingOnlyAnAuthorizedReferenceOrAUniqueRevalidatedHistoricalReceipt(String kind) {
    var actor = new Actor("test-reader");
    var visible = new HashSet<>(Set.of("one","two"));
    var resources = new ResourceContexts(List.of(new ResourceProvider() {
      public String kind() { return kind; }
      public List<Label> search(Actor reader,String term,int limit) { return List.of(); }
      public List<Label> exact(Actor reader,List<String> terms,int limit) {
        return terms.stream().filter(visible::contains).limit(limit).map(id -> resolve(reader,id).label()).toList();
      }
      public Summary resolve(Actor reader,String id) {
        if (!visible.contains(id) || !reader.equals(actor)) throw new AgentConversations.Missing();
        return new Summary(new Label(new Ref(kind,id),"名称","",List.of(),1),"可核验摘要"+id);
      }
    }), Clock.systemUTC());
    var resolver = new ContextTargets(resources,null);
    var first = new Ref(kind,"one");
    var second = new Ref(kind,"two");
    var current = new TurnIntent.Target(TurnIntent.TargetSource.CURRENT,kind);
    var previous = new TurnIntent.Target(TurnIntent.TargetSource.PREVIOUS,kind);
    var selected = resolver.resolve(actor,current,List.of(first),List.of());
    assertEquals(first,selected.entity());
    assertNull(resolver.resolve(actor,previous,List.of(),List.of(first)));
    assertEquals(first,resolver.resolve(actor,previous,List.of(),selected.evidence()).entity());
    for (var source : List.of(TurnIntent.TargetSource.CURRENT,TurnIntent.TargetSource.PREVIOUS)) {
      assertNull(resolver.resolve(actor,new TurnIntent.Target(source,kind,"two"),List.of(first),selected.evidence()));
      for (String anchor : List.of("one","前面那份"))
        assertEquals(first,resolver.resolve(actor,new TurnIntent.Target(source,kind,anchor),List.of(first),selected.evidence()).entity());
    }
    assertNull(resolver.resolve(actor,previous,List.of(second),selected.evidence()));
    var multiple = new ArrayList<>(selected.evidence());
    multiple.addAll(resolver.resolve(actor,current,List.of(second),List.of()).evidence());
    assertNull(resolver.resolve(actor,previous,List.of(),multiple));
    assertNull(resolver.resolve(new Actor("another"),previous,List.of(),selected.evidence()));
    visible.remove("one");
    assertNull(resolver.resolve(actor,previous,List.of(),selected.evidence()));
  }
}
