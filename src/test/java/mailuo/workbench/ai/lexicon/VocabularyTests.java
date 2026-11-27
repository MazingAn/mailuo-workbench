package mailuo.workbench.ai.lexicon;

import static org.junit.jupiter.api.Assertions.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import mailuo.workbench.ai.lexicon.api.Vocabulary.*;
import mailuo.workbench.ai.lexicon.application.VocabularyService;
import mailuo.workbench.ai.lexicon.port.out.VocabularyStore;
import mailuo.workbench.platform.identity.api.*;

class VocabularyTests {
  static final Instant NOW=Instant.parse("2026-11-26T08:00:00Z");
  static Term term(String id,String text){return new Term(id,text,List.of(),List.of(),id.startsWith("enterprise:")?Kind.INDUSTRY:Kind.EMPLOYEE,id.startsWith("enterprise:")?"enterprise":"directory",null,null,1);}
  static Actor actor(String id,String... permissions){return new Actor(id,false,Set.of(permissions));}
  static final ResourceAccess ACCESS=new ResourceAccess(){
    public boolean permits(Actor actor,String action,String org,String person){return actor.hasPermission(action);}
    public void require(Actor actor,String action,String org,String person){if(!permits(actor,action,org,person))throw new AccessDenied();}
  };
  static class Store implements VocabularyStore {
    final Map<String,Snapshot> snapshots=new HashMap<>();final Map<String,Entry> terms=new HashMap<>();
    public Optional<Snapshot> snapshot(String cursor,String owner,Instant now){return Optional.ofNullable(snapshots.get(cursor)).filter(s->s.owner().equals(owner)&&s.expiresAt().isAfter(now));}
    public void remember(Snapshot snapshot){snapshots.put(snapshot.cursor(),snapshot);}
    public List<Entry> entries(){return List.copyOf(terms.values());}
    public Optional<Entry> entry(String id){return Optional.ofNullable(terms.get(id));}
    public boolean save(String id,long expected,Entry entry){if(terms.get(id)==null?expected!=0:terms.get(id).version()!=expected)return false;terms.put(id,entry);return true;}
  }
  @Test void renameAndDeletionAreRealDeltasAndUnchangedCursorIsReused(){
    var rows=new ArrayList<>(List.of(term("employee:a","王晨"),term("employee:b","李明")));
    var service=new VocabularyService(a->List.copyOf(rows),new Store(),ACCESS,Clock.fixed(NOW,ZoneOffset.UTC));var a=actor("a");
    var first=service.sync(a,null);assertTrue(first.reset());assertEquals(2,first.upserts().size());
    assertEquals(first.cursor(),service.sync(a,first.cursor()).cursor());
    rows.clear();rows.add(term("employee:a","王宸"));var next=service.sync(a,first.cursor());
    assertFalse(next.reset());assertEquals(List.of("employee:b"),next.deletions());assertEquals("王宸",next.upserts().getFirst().text());
  }
  @Test void revokedAuthorityReplacesOldProjectionAndOtherUserCannotUseCursor(){
    var service=new VocabularyService(a->a.hasPermission("directory.read")?List.of(term("employee:a","王晨")):List.of(),new Store(),ACCESS,Clock.fixed(NOW,ZoneOffset.UTC));
    var first=service.sync(actor("a","directory.read"),null);
    var revoked=service.sync(actor("a"),first.cursor());assertTrue(revoked.reset());assertTrue(revoked.upserts().isEmpty());
    var other=service.sync(actor("b"),first.cursor());assertTrue(other.reset());assertTrue(other.upserts().isEmpty());
  }
  @Test void editPreservesPublishedVersionAndPublicationRequiresItsOwnPermission(){
    var service=new VocabularyService(a->List.of(),new Store(),ACCESS,Clock.fixed(NOW,ZoneOffset.UTC));
    var editor=actor("a",VocabularyService.MANAGE);var publisher=actor("b",VocabularyService.PUBLISH);
    var entry=service.edit(editor,term("enterprise:retention","质保金"),0);
    assertTrue(service.sync(editor,null).upserts().isEmpty());
    assertThrows(AccessDenied.class,()->service.publish(editor,entry.draft().id(),1,true));
    service.publish(publisher,entry.draft().id(),1,true);
    service.edit(editor,term("enterprise:retention","履约保证金"),2);
    assertEquals("质保金",service.sync(editor,null).upserts().getFirst().text());
    service.publish(publisher,entry.draft().id(),3,true);assertEquals("履约保证金",service.sync(editor,null).upserts().getFirst().text());
  }
  @Test void staleEditsCannotOverwriteNewerVersionAndBusinessNamesCannotBeWritten(){
    var service=new VocabularyService(a->List.of(),new Store(),ACCESS,Clock.fixed(NOW,ZoneOffset.UTC));var a=actor("a",VocabularyService.MANAGE);
    service.edit(a,term("enterprise:x","质保金"),0);
    assertThrows(IllegalStateException.class,()->service.edit(a,term("enterprise:x","验收款"),0));
    assertThrows(IllegalArgumentException.class,()->service.edit(a,term("employee:a","改员工名"),0));
  }
  @Test void expiredCursorProducesFullSnapshot(){
    var store=new Store();var service=new VocabularyService(a->List.of(term("employee:a","王晨")),store,ACCESS,Clock.fixed(NOW,ZoneOffset.UTC));
    var first=service.sync(actor("a"),null);var later=new VocabularyService(a->List.of(term("employee:a","王晨")),store,ACCESS,Clock.fixed(NOW.plusSeconds(7201),ZoneOffset.UTC));
    assertTrue(later.sync(actor("a"),first.cursor()).reset());
  }
  @Test void departmentTermsUseResourceScopeAndCannotMoveAcrossScopes(){
    ResourceAccess scoped=new ResourceAccess(){public boolean permits(Actor a,String p,String org,String id){return a.superAdmin()||a.grantedPermissions().contains(p+"@"+org);}public void require(Actor a,String p,String org,String id){if(!permits(a,p,org,id))throw new AccessDenied();}};
    var service=new VocabularyService(a->List.of(),new Store(),scoped,Clock.fixed(NOW,ZoneOffset.UTC));var admin=new Actor("admin",true);
    var department=new Term("enterprise:sales","商务会签",List.of(),List.of(),Kind.INDUSTRY,"enterprise",null,"sales",0);
    service.edit(admin,department,0);service.publish(admin,department.id(),1,true);
    assertEquals(1,service.sync(actor("sales",VocabularyService.READ+"@sales"),null).upserts().size());
    assertTrue(service.sync(actor("tech",VocabularyService.READ+"@tech"),null).upserts().isEmpty());
    var moved=new Term(department.id(),department.text(),List.of(),List.of(),Kind.INDUSTRY,"enterprise",null,"tech",0);
    assertThrows(IllegalArgumentException.class,()->service.edit(admin,moved,2));
  }
  @Test void wordProjectionNormalizesWhitespaceAndRejectsUnsupportedReadings(){
    var value=new Term("enterprise:x","  质保\n金  ",List.of("别\t称"),List.of("zhi bao jin"),Kind.INDUSTRY,"enterprise",null,null,0);
    assertEquals("质保 金",value.text());assertEquals(List.of("别 称"),value.aliases());
    assertThrows(IllegalArgumentException.class,()->new Term("enterprise:x","质保金",List.of(),List.of("zhi4 bao3 jin1"),Kind.INDUSTRY,"enterprise",null,null,0));
  }
}
