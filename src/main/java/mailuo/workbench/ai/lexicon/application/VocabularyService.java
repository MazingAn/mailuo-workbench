package mailuo.workbench.ai.lexicon.application;

import java.time.Clock;
import java.time.Duration;
import java.util.*;
import mailuo.workbench.ai.lexicon.api.Vocabulary.*;
import mailuo.workbench.ai.lexicon.port.out.VocabularySources;
import mailuo.workbench.ai.lexicon.port.out.VocabularyStore;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.ResourceAccess;

public final class VocabularyService {
  public static final String READ = "speech.lexicon.read", MANAGE = "speech.lexicon.manage", PUBLISH = "speech.lexicon.publish";
  private final VocabularySources sources;
  private final VocabularyStore store;
  private final ResourceAccess access;
  private final Clock clock;
  public VocabularyService(VocabularySources sources, VocabularyStore store, ResourceAccess access, Clock clock) {
    this.sources=sources; this.store=store; this.access=access; this.clock=clock;
  }
  public Sync sync(Actor actor, String cursor) {
    if (cursor != null && !cursor.matches("[a-f0-9-]{36}")) throw new IllegalArgumentException("词库同步游标无效");
    var terms = new TreeMap<String,Term>();
    for (var term : sources.authorizedTerms(actor)) put(terms, term);
    for (var entry : store.entries()) {
      var term = entry.published();
      if (term != null && (term.organizationId() == null || access.permits(actor, READ, term.organizationId(), null))) put(terms,term);
    }
    if (terms.size() > 50_000) throw new IllegalStateException("授权词库超过单包容量，需要分包同步，未截断数据");
    var now = clock.instant();
    var authorization = authorization(actor);
    var previous = cursor == null ? Optional.<VocabularyStore.Snapshot>empty() : store.snapshot(cursor, actor.employeeId(), now);
    boolean reset = previous.isEmpty() || !previous.get().authorization().equals(authorization);
    var old = new HashMap<String,Term>();
    if (!reset) previous.get().terms().forEach(t -> old.put(t.id(), t));
    var upserts = terms.values().stream().filter(t -> !t.equals(old.get(t.id()))).toList();
    var deletions = old.keySet().stream().filter(id -> !terms.containsKey(id)).sorted().toList();
    String next = previous.isPresent() && !reset && upserts.isEmpty() && deletions.isEmpty() ? cursor : UUID.randomUUID().toString();
    if (!Objects.equals(next,cursor)) store.remember(new VocabularyStore.Snapshot(next, actor.employeeId(), authorization, now.plus(Duration.ofHours(2)), List.copyOf(terms.values())));
    return new Sync(next, reset, authorization, now.plus(Duration.ofMinutes(15)), upserts, deletions);
  }
  private static void put(Map<String,Term> terms, Term term) {
    if (terms.putIfAbsent(term.id(),term) != null) throw new IllegalStateException("词库来源产生重复编号");
  }
  /** 只表达授权快照，不包含名字和客户资料；各来源每次同步仍重新按资源过滤。 */
  static String authorization(Actor actor) {
    var rows = new TreeSet<String>();
    rows.add(actor.employeeId()); rows.add(Boolean.toString(actor.superAdmin())); rows.addAll(actor.grantedPermissions());
    if (actor.authorities()!=null) for(var a:actor.authorities()) rows.add(a.scope()+":"+new TreeSet<>(a.permissions())+":"+new TreeSet<>(a.organizationIds()));
    return UUID.nameUUIDFromBytes(String.join("\n",rows).getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
  }
  public List<Entry> management(Actor actor) {
    return store.entries().stream().filter(e -> access.permits(actor,MANAGE,e.draft().organizationId(),null)
        || access.permits(actor,PUBLISH,e.draft().organizationId(),null)).toList();
  }
  public Entry edit(Actor actor, Term term, long expected) {
    if (term.kind()!=Kind.INDUSTRY || !term.source().equals("enterprise") || !term.id().startsWith("enterprise:"))
      throw new IllegalArgumentException("只可维护企业术语；员工、客户标准名称须在所属业务中修改");
    var old = store.entry(term.id());
    old.ifPresent(e -> access.require(actor,MANAGE,e.draft().organizationId(),null));
    if(old.isPresent()&&!Objects.equals(old.get().draft().organizationId(),term.organizationId()))
      throw new IllegalArgumentException("词条不能直接跨授权范围移动，请停用后在新范围新建");
    access.require(actor,MANAGE,term.organizationId(),null);
    var saved = new Entry(new Term(term.id(),term.text(),term.aliases(),term.pronunciations(),term.kind(),"enterprise",null,term.organizationId(),expected+1),old.map(Entry::published).orElse(null),expected+1);
    if (!store.save(term.id(),expected,saved)) throw new IllegalStateException("词条已有更新，请重新读取");
    return saved;
  }
  public Entry publish(Actor actor, String id, long expected, boolean enabled) {
    var old=store.entry(id).orElseThrow(()->new IllegalArgumentException("企业词条不存在"));
    access.require(actor,PUBLISH,old.draft().organizationId(),null);
    var next=new Entry(old.draft(),enabled?old.draft():null,expected+1);
    if(!store.save(id,expected,next))throw new IllegalStateException("词条已有更新，请重新读取");
    return next;
  }
}
