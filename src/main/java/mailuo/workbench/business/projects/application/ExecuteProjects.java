package mailuo.workbench.business.projects.application;
import java.time.*;
import java.util.*;
import mailuo.workbench.business.projects.api.ProjectExecution.*;
import mailuo.workbench.business.projects.api.ProjectFile.Project;
import mailuo.workbench.business.projects.api.ProjectFile.Status;
import mailuo.workbench.business.projects.port.out.ProjectExecutionStore;
import mailuo.workbench.platform.directory.api.DirectoryRoster;
import mailuo.workbench.platform.identity.api.*;

public final class ExecuteProjects {
  private final Projects projects; private final ProjectExecutionStore store; private final ResourceAccess access;
  private final DirectoryRoster directory; private final Clock clock;
  public ExecuteProjects(Projects projects, ProjectExecutionStore store, ResourceAccess access, DirectoryRoster directory, Clock clock) {
    this.projects=projects;this.store=store;this.access=access;this.directory=directory;this.clock=clock;
  }
  public View open(Actor actor,String id) {
    var project=projects.requireReadable(actor,id);
    var plan=store.find(id).orElseGet(()->initial(project));
    return view(actor,project,plan);
  }
  private Plan initial(Project p) {
    var steps=new ArrayList<Step>();int index=0;
    for(var phase:p.template().phases()) steps.add(new Step("phase-"+(++index),phase,
        mailuo.workbench.business.projects.domain.ProjectPhaseGuidance.forPhase(p.template(),index-1),StepState.TODO,p.information().ownerId(),null,null,null,null));
    return new Plan(p.id(),0,false,steps,null,null);
  }
  private View view(Actor actor,Project p,Plan plan) {
    long done=plan.steps().stream().filter(s->terminal(s.state())).count();
    String state=done==plan.steps().size()?"COMPLETED":plan.steps().stream().anyMatch(s->s.state()==StepState.BLOCKED)?"BLOCKED"
        :plan.steps().stream().anyMatch(s->s.state()!=StepState.TODO)?"IN_PROGRESS":"NOT_STARTED";
    String next=plan.steps().stream().filter(s->!terminal(s.state())).map(Step::id).findFirst().orElse(null);
    return new View(plan,state,plan.steps().isEmpty()?0:(int)(done*100/plan.steps().size()),next,
        access.permits(actor,"projects.manage",p.information().organizationId(),p.information().ownerId()));
  }
  private boolean terminal(StepState state) { return state==StepState.DONE||state==StepState.SKIPPED; }
  private String text(String value,int max,String label) {
    if(value==null||value.isBlank())return null;
    if(value.length()>max||value.indexOf('\0')>=0)throw new IllegalArgumentException(label+"过长或包含无效字符");return value.strip();
  }
  private String date(String value) {
    if(value==null||value.isBlank())return null;
    try{if(!LocalDate.parse(value).toString().equals(value))throw new DateTimeException("date");return value;}
    catch(DateTimeException invalid){throw new IllegalArgumentException("请使用有效的YYYY-MM-DD日期");}
  }
  public View change(Actor actor,String id,Change input) {
    var project=projects.requireReadable(actor,id);
    access.require(actor,"projects.manage",project.information().organizationId(),project.information().ownerId());
    if(project.information().status()==Status.ARCHIVED)throw new IllegalStateException("项目已归档，先恢复项目档案再修改执行计划");
    var current=store.find(id).orElseGet(()->initial(project));
    if(input.version()!=current.version())throw new IllegalStateException("执行计划已有更新，请刷新后核对");
    if(input.steps()==null||input.steps().isEmpty()||input.steps().size()>100)throw new IllegalArgumentException("执行计划需要1至100项");
    var allowedOwners=projects.owners(actor,project.information().organizationId(),"").stream().map(mailuo.workbench.business.projects.api.ProjectFile.PersonOption::id).collect(java.util.stream.Collectors.toSet());
    var ids=new HashSet<String>();var steps=new ArrayList<Step>();boolean priorDone=true;
    for(var step:input.steps()) {
      if(step.id()==null||!step.id().matches("[a-zA-Z0-9_-]{1,80}")||!ids.add(step.id())||step.state()==null)throw new IllegalArgumentException("阶段编号或状态无效");
      var title=text(step.title(),160,"阶段名称");if(title==null)throw new IllegalArgumentException("请填写阶段名称");
      if(step.ownerId()==null||directory.findPerson(step.ownerId()).isEmpty())throw new IllegalArgumentException("请选择有效的阶段负责人");
      boolean unchangedOwner=current.steps().stream().anyMatch(old->old.id().equals(step.id())&&old.ownerId().equals(step.ownerId()));
      if(!unchangedOwner&&!allowedOwners.contains(step.ownerId()))throw new IllegalArgumentException("阶段负责人须在当前部门可分配人员中选择");
      var planned=date(step.plannedOn());var completed=date(step.completedOn());
      var evidence=text(step.evidence(),3000,"完成依据");var note=text(step.note(),3000,"说明");
      if(step.state()==StepState.DONE&&(completed==null||evidence==null))throw new IllegalArgumentException("完成阶段需要实际日期和核对依据");
      if(step.state()!=StepState.DONE&&completed!=null)throw new IllegalArgumentException("只有已完成阶段可以填写完成日期");
      if(completed!=null&&LocalDate.parse(completed).isAfter(LocalDate.now(clock)))throw new IllegalArgumentException("完成日期不能晚于今天");
      if((step.state()==StepState.BLOCKED||step.state()==StepState.SKIPPED)&&note==null)throw new IllegalArgumentException("阻塞或跳过阶段需要说明原因");
      if(!input.historical()&&!priorDone&&step.state()!=StepState.TODO)throw new IllegalArgumentException("请先处理前面的阶段；补录过往项目时可选择历史项目");
      if(!input.historical()&&project.information().status()!=Status.ACTIVE&&step.state()!=StepState.TODO)throw new IllegalStateException("请先补齐并启用项目，再开始执行");
      priorDone=priorDone&&terminal(step.state());
      steps.add(new Step(step.id(),title,text(step.guidance(),2000,"阶段引导"),step.state(),step.ownerId(),planned,completed,evidence,note));
    }
    var originalIds=current.steps().stream().map(Step::id).toList();
    if(!ids.containsAll(originalIds))throw new IllegalArgumentException("已有阶段不能直接移除，可填写理由后标记跳过");
    if(!steps.stream().limit(originalIds.size()).map(Step::id).toList().equals(originalIds))throw new IllegalArgumentException("已有阶段顺序不能悄悄重排");
    var updated=new Plan(id,current.version()+1,input.historical(),steps,actor.employeeId(),clock.instant());
    if(!store.save(updated,current.version()))throw new IllegalStateException("执行计划已有更新，请刷新");
    return view(actor,project,updated);
  }
}
