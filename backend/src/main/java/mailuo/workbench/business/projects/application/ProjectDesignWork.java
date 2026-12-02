package mailuo.workbench.business.projects.application;

import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;
import mailuo.workbench.business.projects.api.ProjectDesign.*;
import mailuo.workbench.business.projects.api.ProjectFile.PersonOption;
import mailuo.workbench.business.projects.api.ProjectFile.Project;
import mailuo.workbench.business.projects.api.ProjectReferences.Missing;
import mailuo.workbench.business.projects.domain.DesignWorkPackages;
import mailuo.workbench.business.projects.port.out.DesignDocuments;
import mailuo.workbench.platform.directory.api.DirectoryRoster;
import mailuo.workbench.platform.identity.api.*;
import mailuo.workbench.platform.task.api.ProjectWorkItems;
import mailuo.workbench.platform.task.api.ProjectWorkItems.Item;
import mailuo.workbench.platform.task.api.ProjectWorkItems.State;

public final class ProjectDesignWork {
  private final Projects projects;
  private final ExecuteProjects execution;
  private final DirectoryRoster directory;
  private final DesignDocuments documents;
  private final ProjectWorkItems tasks;
  private final Clock clock;

  public ProjectDesignWork(Projects projects, ExecuteProjects execution, DirectoryRoster directory,
      DesignDocuments documents, ProjectWorkItems tasks, Clock clock) {
    this.projects=projects; this.execution=execution; this.directory=directory;
    this.documents=documents; this.tasks=tasks; this.clock=clock;
  }
  private record Access(Project project, boolean editor, boolean reviewer, List<PersonOption> participants) {
    void requireEditor() { if (!editor) throw new AccessDenied(); }
  }
  private Access access(Actor actor, String projectId) {
    var project = projects.requireReadable(actor, projectId);
    var projectOwner = project.information().ownerId();
    var registered = new LinkedHashSet<String>();
    registered.add(projectOwner);
    execution.open(actor,projectId).plan().steps().forEach(step -> registered.add(step.ownerId()));
    boolean manager = projects.canManage(actor,project);
    boolean eligible = actor.superAdmin() || !directory.unavailableForWork(actor.employeeId());
    boolean editor = eligible && (manager || registered.contains(actor.employeeId()));
    boolean reviewer = eligible && (manager || projectOwner.equals(actor.employeeId()));
    if (!editor) return new Access(project,false,reviewer,List.of());
    registered.add(actor.employeeId());
    var options = new ArrayList<PersonOption>();
    for (String id : registered) {
      if (id == null || directory.unavailableForWork(id)) continue;
      if (!id.equals(actor.employeeId()) && !projects.canRead(new Actor(id), project)) continue;
      directory.findPerson(id).ifPresent(person -> options.add(new PersonOption(id,person.displayName())));
    }
    return new Access(project,true,reviewer,List.copyOf(options));
  }
  private View view(Actor actor, Access scope) {
    String project = scope.project().id();
    var items = tasks.list(project).stream().map(item -> task(actor,item,scope)).toList();
    return new View(documents.current(project).orElse(null),scope.editor(),scope.participants(),items);
  }
  private Task task(Actor actor, Item item, Access scope) {
    var source = item.source();
    var events = item.history().stream().map(entry -> new Event(switch (entry.state()) {
      case IN_PROGRESS -> "CONFIRMED";
      case IN_REVIEW -> "SUBMITTED";
      case RETURNED -> "RETURNED";
      case PASSED -> "PASSED";
    }, entry.actorId(),entry.at(),entry.note())).toList();
    boolean owner = item.ownerId().equals(actor.employeeId());
    return new Task(item.id(),item.projectId(),source.documentVersion(),source.documentTitle(),source.sourceKey(),
        source.sourceTitle(),source.sourceText(),item.title(),item.guidance(),item.acceptanceCriteria(),item.ownerId(),
        item.state().name(),item.version(),events, owner && (item.state()==State.IN_PROGRESS || item.state()==State.RETURNED),
        !owner && scope.reviewer() && item.state()==State.IN_REVIEW, source.parentTaskId(), source.parentDocumentVersion());
  }
  public View open(Actor actor,String project) { return view(actor,access(actor,project)); }
  public List<RecentTopic> recentTopics(Actor actor) {
    var result=new ArrayList<RecentTopic>();
    for(var topic:documents.recentTopics(actor.employeeId())) {
      try {
        var scope=access(actor,topic.projectId());
        if(scope.editor()) result.add(new RecentTopic(topic.projectId(),topic.mode(),scope.project().information().name()));
      } catch(AccessDenied | Missing unavailable) { /* A prior conversation does not grant project access. */ }
      if(result.size()==6) break;
    }
    return result;
  }
  public List<TopicTurn> topic(Actor actor,String project,String mode) {
    access(actor,project).requireEditor();
    if (!Set.of("architect","developer").contains(mode)) throw new IllegalArgumentException("设计专题无效");
    return documents.topic(project,actor.employeeId(),mode);
  }
  public TopicTurn addTurn(Actor actor,String project,String mode,TopicEdit edit) {
    var history=topic(actor,project,mode);
    if (edit==null || edit.turn()==null || edit.turn().id()==null) throw new IllegalArgumentException("设计答复不完整");
    var t=edit.turn();
    var turn=new TopicTurn(t.id(),required(t.section(),"章节",80),required(t.question(),"设计问题",4000),
        required(t.answer(),"答复",8000),t.insertText()==null || t.insertText().isBlank()?"":required(t.insertText(),"建议内容",12000));
    for (var existing:history) if (existing.id().equals(turn.id())) {
      if (existing.equals(turn)) return existing;
      throw new IllegalStateException("本轮答复已保存，请重新打开专题");
    }
    if (!Objects.equals(edit.after(),history.isEmpty()?null:history.get(history.size()-1).id()))
      throw new IllegalStateException("专题已有新消息，请刷新后继续");
    documents.appendTurn(project,actor.employeeId(),mode,turn);
    return turn;
  }
  public Document revision(Actor actor,String project,long version) {
    projects.requireReadable(actor,project);
    return documents.revision(project,version).orElseThrow(Missing::new);
  }
  public View save(Actor actor,String project,Edit change) {
    var scope=access(actor,project);
    scope.requireEditor();
    if (change==null) throw new IllegalArgumentException("请填写设计文档");
    long expected=version(change.version());
    var title=required(change.title(),"文档标题",160);
    var body=required(change.body(),"设计正文",60_000);
    var current=documents.current(project).orElse(null);
    long actual=current==null?0:current.version();
    if (current!=null && title.equals(current.title()) && body.equals(current.body())
        && (expected==actual || expected==actual-1 && actor.employeeId().equals(current.authorId()))) return view(actor,scope);
    if (expected!=actual) throw new IllegalStateException("设计文档已有新版本，请重新读取后核对");
    var next=new Document(actual+1,title,body,actor.employeeId(),Instant.ofEpochMilli(clock.millis()));
    if (!documents.append(project,next)) throw new IllegalStateException("设计文档已同时更新，请重新读取");
    return view(actor,scope);
  }
  public Suggestions suggestions(Actor actor,String project) {
    var scope=access(actor,project);
    scope.requireEditor();
    return suggest(project);
  }
  private Suggestions suggest(String project) {
    var doc=documents.current(project).orElseThrow(()->new IllegalStateException("请先保存技术设计文档"));
    var confirmed=tasks.list(project).stream().collect(Collectors.toMap(item->item.source().sourceKey(),Item::id));
    return DesignWorkPackages.read(doc,confirmed);
  }
  public View confirm(Actor actor,String project,Confirm change) {
    var scope=access(actor,project);
    scope.requireEditor();
    if (change==null) throw new IllegalArgumentException("请核对要创建的设计任务");
    long sourceVersion=version(change.documentVersion());
    var doc=documents.current(project).orElseThrow(()->new IllegalStateException("请先保存技术设计文档"));
    if (doc.version()!=sourceVersion) throw new IllegalStateException("用于拆解的设计版本已更新，请重新拆解");
    var item=DesignWorkPackages.read(doc,Map.of()).items().stream()
        .filter(s->s.sourceKey().equals(change.sourceKey())).findFirst()
        .orElseThrow(()->new IllegalArgumentException("工作包与当前文档不一致，请重新拆解"));
    String owner=change.ownerId()==null?actor.employeeId():change.ownerId().strip();
    if (scope.participants().stream().noneMatch(person->person.id().equals(owner)))
      throw new IllegalArgumentException("任务负责人须为当前可访问项目并可工作的项目参与人");
    Item parent = parentFor(project,item,change.parentTaskId());
    var source=new ProjectWorkItems.Source(doc.version(),doc.title(),item.sourceKey(),item.sourceTitle(),item.sourceText(),
        parent==null?null:parent.id(),parent==null?null:parent.source().documentVersion());
    tasks.create(project,item.sourceKey(),confirmedText(change.title(),"任务名称",160),
        confirmedText(change.guidance(),"实施指导",3000),confirmedText(change.criterion(),"可核查结果",3000),
        actor.employeeId(),owner,scope.project().information().organizationId(),source);
    return view(actor,scope);
  }
  private Item parentFor(String project, Proposal child, String requested) {
    var declared = child.parentTaskId();
    if (requested != null && declared != null && !requested.equals(declared))
      throw new IllegalArgumentException("所选父任务与已保存的交付项不一致");
    var id = requested != null ? requested : declared;
    if (id == null) return null;
    if (!DesignWorkPackages.validParentId(id)) throw new IllegalArgumentException("父任务编号无效");
    var parent = tasks.find(id).filter(task -> task.projectId().equals(project))
        .orElseThrow(() -> new IllegalArgumentException("请从本项目已确认的任务中选择父任务"));
    if (parent.source().sourceKey().equals(child.sourceKey()))
      throw new IllegalArgumentException("任务不能作为自身的父任务");
    if (!DesignWorkPackages.quotesParentSource(child,parent.source().sourceText()))
      throw new IllegalArgumentException("交付项的需求依据与父任务确认时的设计原文不一致，请重新核对后保存");
    return parent;
  }
  private Item ownedByProject(String project,String id) {
    return tasks.find(id).filter(task->task.projectId().equals(project)).orElseThrow(Missing::new);
  }
  public View submit(Actor actor,String project,String id,Submission input) {
    var scope=access(actor,project);
    var item=ownedByProject(project,id);
    if (!item.ownerId().equals(actor.employeeId()) || directory.unavailableForWork(actor.employeeId())) throw new AccessDenied();
    if (input==null) throw new IllegalArgumentException("请提交执行证据");
    tasks.submit(id,version(input.version()),actor.employeeId(),confirmedText(input.evidence(),"执行证据",3000));
    return view(actor,scope);
  }
  public View review(Actor actor,String project,String id,Review input) {
    var scope=access(actor,project);
    var item=ownedByProject(project,id);
    if (!scope.reviewer() || item.ownerId().equals(actor.employeeId())) throw new AccessDenied();
    if (input==null || input.passed()==null) throw new IllegalArgumentException("请选择通过或退回");
    tasks.review(id,version(input.version()),actor.employeeId(),input.passed(),confirmedText(input.result(),"检查结论",3000));
    return view(actor,scope);
  }
  private long version(Long expected) {
    if (expected==null || expected<0) throw new IllegalArgumentException("请提供当前版本");
    return expected;
  }
  private String confirmedText(String value,String field,int max) {
    var text=required(value,field,max);
    if (!DesignWorkPackages.concrete(text)) throw new IllegalArgumentException(field+"需要填写实际内容");
    return text;
  }
  private String required(String value,String field,int max) {
    if (value==null || value.isBlank() || value.strip().length()>max)
      throw new IllegalArgumentException(field+"须填写且不能超过 "+max+" 字符");
    return value.strip();
  }
}
