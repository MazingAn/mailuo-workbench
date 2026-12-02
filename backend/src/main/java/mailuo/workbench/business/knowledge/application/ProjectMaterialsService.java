package mailuo.workbench.business.knowledge.application;
import java.io.*;
import java.time.Clock;
import java.util.*;
import java.util.function.Predicate;
import mailuo.workbench.business.knowledge.api.ProjectMaterials.*;
import mailuo.workbench.business.knowledge.port.out.*;
import mailuo.workbench.platform.evidence.api.OriginalFiles;
import mailuo.workbench.platform.identity.api.*;
public final class ProjectMaterialsService {
  private final ProjectKnowledge knowledge;private final KnowledgeProjects projects;private final ProjectMaterialsStore store;
  private final OriginalFiles originals;private final ProjectMaterialText text;private final ProjectKnowledgeAccess access;private final Clock clock;
  public ProjectMaterialsService(ProjectKnowledge knowledge,KnowledgeProjects projects,ProjectMaterialsStore store,OriginalFiles originals,ProjectMaterialText text,ProjectKnowledgeAccess access,Clock clock){
    this.knowledge=knowledge;this.projects=projects;this.store=store;this.originals=originals;this.text=text;this.access=access;this.clock=clock;
  }
  private ProjectKnowledgeAccess.Read read(Actor actor, String project) {
    return access.requireRead(actor, projects.requireReadable(actor, project));
  }
  private Predicate<Document> visible(Actor actor, Set<String> ids) {
    var explicit = new HashSet<String>();
    for (var id : ids) if (read(actor, id).explicit()) explicit.add(id);
    boolean finance = !explicit.isEmpty() && access.finance(actor);
    return doc -> ids.contains(doc.projectId()) && (!doc.financeTagged() || finance && explicit.contains(doc.projectId()));
  }
  public List<Document> list(Actor actor,String project){
    var visible = visible(actor, Set.of(project));
    return store.list(project).stream().filter(visible).toList();
  }
  public void requireReadable(Actor actor,String project){read(actor,project);}
  public Set<String> visibleIds(Actor actor, String projectId, Set<String> ids) {
    if (ids.isEmpty()) return Set.of();
    var allowed = visible(actor, Set.of(projectId));
    return store.labels(projectId, ids).stream().filter(allowed).map(Document::id).collect(java.util.stream.Collectors.toSet());
  }
  public List<Document> searchLabels(Actor actor,Set<String> projects,String query,int limit){
    return store.searchLabels(projects,query,limit,visible(actor,projects));
  }
  public List<StageSource> stageSources(Actor actor, String project, String title, String recordedEvidence, List<String> relatedSections) {
    var visible = visible(actor, Set.of(project));
    var terms = new LinkedHashSet<String>();
    terms.add(title);
    // e.g. “联调验收” also matches the archived “接口联调记录” and “验收清单”.
    if (title.codePointCount(0, title.length()) >= 4) {
      terms.add(title.substring(0, title.offsetByCodePoints(0, 2)));
      terms.add(title.substring(title.offsetByCodePoints(title.length(), -2)));
    }
    var candidates = new LinkedHashMap<String,Document>();
    if (recordedEvidence != null && !recordedEvidence.isBlank())
      store.searchLabels(Set.of(project), "", 64, visible).stream().filter(d -> recordedEvidence.contains(d.title()) || recordedEvidence.contains(d.filename()))
          .forEach(d -> candidates.put(d.id(), d));
    for (var term : terms) {
      for (var doc : store.searchLabels(Set.of(project), term, 12, visible)) candidates.putIfAbsent(doc.id(), doc);
    }
    // Preserve the template's first-choice section even when another section has many newer documents.
    for (var section : relatedSections) {
      if ("contracts".equals(section)) continue;
      store.sectionLabels(project, List.of(section), 3, visible).forEach(d -> candidates.putIfAbsent(d.id(), d));
    }
    return candidates.values().stream().filter(d -> project.equals(d.projectId()) && !"contracts".equals(d.section())).limit(3)
        .map(label -> document(actor, project, label.id()))
        .map(doc -> new StageSource(doc.id(), doc.version(), doc.title(), clip(doc.summary(), 480), clip(doc.excerpt(), 800))).toList();
  }
  private static String clip(String text, int limit) {
    return text == null || text.codePointCount(0,text.length()) <= limit ? text : text.substring(0,text.offsetByCodePoints(0,limit));
  }
  private ProjectMaterialsStore.Stored readableDocument(Actor actor, String project, String id) {
    var visible = visible(actor, Set.of(project));
    var result = store.document(id).orElseThrow(() -> new IllegalArgumentException("项目资料不存在"));
    if (!visible.test(result.document())) throw new AccessDenied();
    return result;
  }
  public Document document(Actor actor,String project,String id){return readableDocument(actor,project,id).document();}
  public Detail detail(Actor actor, String project, String id) {
    var stored = readableDocument(actor, project, id);
    if (stored.sourceContractId() != null) {
      try {
        var source = projects.confirmedContract(actor, project, stored.sourceContractId());
        return new Detail(stored.document(), source.orElse(null));
      } catch (AccessDenied unavailable) {
        // 项目资料的阅读范围独立于来源合同。
      }
    }
    return new Detail(stored.document(), null);
  }
  public InputStream original(Actor actor,String project,String id)throws IOException{
    var original = readableDocument(actor,project,id).original();
    if (original == null) throw new IllegalStateException("原件校验信息缺失，无法读取归档原件");
    return originals.openVerified(original);
  }
  private String value(String v,int max,boolean required){if(v==null||v.isBlank()){if(required)throw new IllegalArgumentException("请补齐必要内容");return null;}if(v.length()>max||v.indexOf('\0')>=0)throw new IllegalArgumentException("内容过长或包含无效字符");return v.strip();}
  private void requireUpload(Actor actor, String project, String sourceContract) {
    var scope = projects.requireReadable(actor, project);
    access.requireRead(actor, scope);
    access.requireManage(actor, scope);
    if (sourceContract != null) projects.requireConfirmedContract(actor, project, sourceContract);
  }
  public Document upload(Actor actor,String project,Upload input,InputStream source)throws IOException{
    return prepareUpload(actor,project,input,source).apply(actor);
  }
  public java.util.function.Function<Actor,Document> prepareUpload(Actor actor,String project,Upload input,InputStream source)throws IOException{
    requireUpload(actor,project,input.sourceContractId());var space=knowledge.open(actor,project);
    if(input.filename()==null||input.filename().length()>240||input.filename().chars().anyMatch(Character::isISOControl)||input.filename().contains("/")||input.filename().contains("\\")||!input.filename().toLowerCase(Locale.ROOT).matches(".*\\.(pdf|docx|txt|md|csv|json|log|xlsx|png|jpg|jpeg)$"))throw new IllegalArgumentException("请选择PDF、Office、文字或图片项目资料");
    if(space.sections().stream().noneMatch(s->s.code().equals(input.section())))throw new IllegalArgumentException("请选择本项目的知识分区");
    var bytes=source.readNBytes(20*1024*1024+1);if(bytes.length==0||bytes.length>20*1024*1024)throw new IllegalArgumentException("项目资料每份需要1字节至20MB");
    var title=value(input.title(),240,true);var summary=value(input.summary(),4000,false);
    var tags=input.tags()==null?List.<String>of():input.tags().stream().map(t->value(t,60,true)).distinct().toList();if(tags.size()>20)throw new IllegalArgumentException("每份资料最多20个标签");
    var extracted=text.read(input.filename(),bytes);
    if(extracted.text().isBlank()&&summary==null)throw new IllegalArgumentException("这份资料暂不能提取文字，请填写人工摘要后上传");
    var blob=originals.put(new ByteArrayInputStream(bytes));
    return current -> {
      if (!current.employeeId().equals(actor.employeeId())) throw new AccessDenied();
      requireUpload(current,project,input.sourceContractId());
      String documentId = UUID.randomUUID().toString();
      if (input.requestId() != null) {
        var key = UUID.fromString(input.requestId());
        documentId = UUID.nameUUIDFromBytes((project + "/" + actor.employeeId() + "/" + key)
            .getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
        var stored = store.document(documentId);
        if (stored.isPresent()) {
          var previous = stored.get();
          var d = previous.document();
          if (Objects.equals(previous.original(),blob) && Objects.equals(input.sourceContractId(),previous.sourceContractId())
              && d.filename().equals(input.filename()) && d.title().equals(title) && d.section().equals(input.section())
              && Objects.equals(summary,d.summary()) && tags.equals(d.tags())) return d;
          throw new IllegalStateException("同一归档请求的内容已有变化，请重新选择资料");
        }
      }
      var result=new Document(documentId,project,1,input.filename(),title,input.section(),summary,extracted.text(),tags,extracted.note(),actor.employeeId(),clock.instant(),blob.size());
      store.insert(new ProjectMaterialsStore.Stored(result,blob,input.sourceContractId()));return result;
    };
  }
  public Review review(Actor actor, String project) {
    var scope = read(actor, project);
    var current = store.review(project).orElse(null);
    if (current == null || !current.published() && !scope.explicit())
      return new Review(project,0,null,null,null,null,null,List.of(),false,null,null);
    // The retrospective may quote its sources. Recheck their current classification before sharing its text.
    if (!current.documentIds().isEmpty()) {
      var visible = visible(actor, Set.of(project));
      for (var id : current.documentIds())
        if (store.document(id).filter(stored -> visible.test(stored.document())).isEmpty()) throw new AccessDenied();
    }
    return current;
  }
  public Review saveReview(Actor actor,String project,ReviewInput input){
    access.requireManage(actor,projects.requireReadable(actor,project));var current=review(actor,project);if(current.version()!=input.version())throw new IllegalStateException("复盘已有更新，请重新读取");
    var ids=input.documentIds()==null?List.<String>of():input.documentIds().stream().distinct().toList();if(ids.size()>50)throw new IllegalArgumentException("复盘最多引用50份资料");for(var id:ids)document(actor,project,id);
    var expected=value(input.expected(),6000,input.published());var actual=value(input.actual(),6000,input.published());var causes=value(input.causes(),6000,input.published());
    var lessons=value(input.lessons(),6000,input.published());var actions=value(input.actions(),6000,input.published());
    var result=new Review(project,current.version()+1,expected,actual,causes,lessons,actions,ids,input.published(),actor.employeeId(),clock.instant());
    if(!store.save(result,current.version()))throw new IllegalStateException("复盘已有更新，请重新读取");return result;
  }
}
