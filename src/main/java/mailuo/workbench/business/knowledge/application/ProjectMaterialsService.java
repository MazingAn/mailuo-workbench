package mailuo.workbench.business.knowledge.application;
import java.io.*;
import java.time.Clock;
import java.util.*;
import mailuo.workbench.business.knowledge.api.ProjectMaterials.*;
import mailuo.workbench.business.knowledge.port.out.*;
import mailuo.workbench.platform.evidence.api.OriginalFiles;
import mailuo.workbench.platform.identity.api.*;
public final class ProjectMaterialsService {
  private final ProjectKnowledge knowledge;private final KnowledgeProjects projects;private final ProjectMaterialsStore store;
  private final OriginalFiles originals;private final ProjectMaterialText text;private final ResourceAccess access;private final Clock clock;
  public ProjectMaterialsService(ProjectKnowledge knowledge,KnowledgeProjects projects,ProjectMaterialsStore store,OriginalFiles originals,ProjectMaterialText text,ResourceAccess access,Clock clock){
    this.knowledge=knowledge;this.projects=projects;this.store=store;this.originals=originals;this.text=text;this.access=access;this.clock=clock;
  }
  private void require(Actor actor,String project,boolean manage){var scope=projects.requireReadable(actor,project);access.require(actor,manage?"knowledge.manage":"knowledge.read",scope.organizationId(),scope.ownerId());}
  public List<Document> list(Actor actor,String project){require(actor,project,false);return store.list(project);}
  public void requireReadable(Actor actor,String project){require(actor,project,false);}
  public List<Document> searchLabels(Actor actor,Set<String> projects,String query,int limit){for(var project:projects)require(actor,project,false);return store.searchLabels(projects,query,limit);}
  public Document document(Actor actor,String project,String id){require(actor,project,false);var result=store.document(id).orElseThrow(()->new IllegalArgumentException("项目资料不存在"));if(!result.document().projectId().equals(project))throw new AccessDenied();return result.document();}
  public InputStream original(Actor actor,String project,String id)throws IOException{document(actor,project,id);return originals.openVerified(store.document(id).orElseThrow().original());}
  private String value(String v,int max,boolean required){if(v==null||v.isBlank()){if(required)throw new IllegalArgumentException("请补齐必要内容");return null;}if(v.length()>max||v.indexOf('\0')>=0)throw new IllegalArgumentException("内容过长或包含无效字符");return v.strip();}
  public Document upload(Actor actor,String project,Upload input,InputStream source)throws IOException{
    require(actor,project,true);var space=knowledge.open(actor,project);
    if(input.filename()==null||input.filename().length()>240||input.filename().chars().anyMatch(Character::isISOControl)||input.filename().contains("/")||input.filename().contains("\\")||!input.filename().toLowerCase(Locale.ROOT).matches(".*\\.(pdf|docx|txt|md|csv|json|log|xlsx|png|jpg|jpeg)$"))throw new IllegalArgumentException("请选择PDF、Office、文字或图片项目资料");
    if(space.sections().stream().noneMatch(s->s.code().equals(input.section())))throw new IllegalArgumentException("请选择本项目的知识分区");
    var bytes=source.readNBytes(20*1024*1024+1);if(bytes.length==0||bytes.length>20*1024*1024)throw new IllegalArgumentException("项目资料每份需要1字节至20MB");
    var title=value(input.title(),240,true);var summary=value(input.summary(),4000,false);
    var tags=input.tags()==null?List.<String>of():input.tags().stream().map(t->value(t,60,true)).distinct().toList();if(tags.size()>20)throw new IllegalArgumentException("每份资料最多20个标签");
    var extracted=text.read(input.filename(),bytes);
    if(extracted.text().isBlank()&&summary==null)throw new IllegalArgumentException("这份资料暂不能提取文字，请填写人工摘要后上传");
    var blob=originals.put(new ByteArrayInputStream(bytes));
    require(actor,project,true);
    var result=new Document(UUID.randomUUID().toString(),project,1,input.filename(),title,input.section(),summary,extracted.text(),tags,extracted.note(),actor.employeeId(),clock.instant());
    store.insert(new ProjectMaterialsStore.Stored(result,blob));return result;
  }
  public Review review(Actor actor,String project){require(actor,project,false);return store.review(project).orElse(new Review(project,0,null,null,null,null,null,List.of(),false,null,null));}
  public Review saveReview(Actor actor,String project,ReviewInput input){
    require(actor,project,true);var current=review(actor,project);if(current.version()!=input.version())throw new IllegalStateException("复盘已有更新，请重新读取");
    var ids=input.documentIds()==null?List.<String>of():input.documentIds().stream().distinct().toList();if(ids.size()>50)throw new IllegalArgumentException("复盘最多引用50份资料");for(var id:ids)document(actor,project,id);
    var expected=value(input.expected(),6000,input.published());var actual=value(input.actual(),6000,input.published());var causes=value(input.causes(),6000,input.published());
    var lessons=value(input.lessons(),6000,input.published());var actions=value(input.actions(),6000,input.published());
    var result=new Review(project,current.version()+1,expected,actual,causes,lessons,actions,ids,input.published(),actor.employeeId(),clock.instant());
    if(!store.save(result,current.version()))throw new IllegalStateException("复盘已有更新，请重新读取");return result;
  }
}
