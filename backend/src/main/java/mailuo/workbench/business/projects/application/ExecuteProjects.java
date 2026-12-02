package mailuo.workbench.business.projects.application;
import java.time.*;
import java.util.*;
import java.math.BigDecimal;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import mailuo.workbench.business.projects.api.ProjectExecution.*;
import mailuo.workbench.business.projects.api.ProjectReferences;
import mailuo.workbench.business.projects.api.ProjectFile.ContractLink;
import mailuo.workbench.business.projects.api.ProjectFile.Project;
import mailuo.workbench.business.projects.api.ProjectFile.Status;
import mailuo.workbench.business.projects.api.ProjectFile.Template;
import mailuo.workbench.business.projects.domain.ProjectPhaseGuidance;
import mailuo.workbench.business.projects.port.out.ProjectExecutionStore;
import mailuo.workbench.business.projects.port.out.ProjectExecutionStore.ConfirmedNote;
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
    var plan=currentPlan(project);
    return view(actor,project,plan);
  }
  private Plan currentPlan(Project project) {
    return store.find(project.id()).orElseGet(() -> initial(project));
  }
  private Map<String,Guide> phaseGuides(Template template) {
    var guides = new LinkedHashMap<String,Guide>();
    for (int index = 0; index < template.phases().size(); index++)
      guides.put("phase-" + (index + 1), ProjectPhaseGuidance.details(template, index));
    return Map.copyOf(guides);
  }
  public StageFacts stageFacts(Actor actor, String projectId, String stepId) {
    var project = projects.requireReadable(actor, projectId);
    var plan = currentPlan(project);
    var step = plan.steps().stream().filter(s -> s.id().equals(stepId)).findFirst()
        .orElseThrow(() -> new IllegalArgumentException("阶段尚未保存或已变更，请重新核对执行计划"));
    int index = plan.steps().indexOf(step);
    var previous = index > 0 ? plan.steps().get(index - 1) : null;
    var facts = new LinkedHashMap<String,String>();
    var visibleFields = Set.of("objective", "scope", "acceptance", "deliverables", "risks");
    for (var field : project.template().fields()) {
      var value = project.information().values().get(field.code());
      if (visibleFields.contains(field.code()) && value != null && !value.isBlank()) {
        int length = Math.min(600, value.codePointCount(0, value.length()));
        facts.put(field.label(), value.substring(0, value.offsetByCodePoints(0, length)));
      }
    }
    String owner = directory.findPerson(step.ownerId()).map(DirectoryRoster.Person::displayName).orElse(null);
    var template = project.template();
    boolean templateStage = index < template.phases().size() && ("phase-" + (index + 1)).equals(stepId);
    String originalTitle = templateStage ? template.phases().get(index) : "";
    var relatedSections = new LinkedHashSet<String>();
    if (templateStage) relatedSections.addAll(ProjectPhaseGuidance.sourceSections(template, index));
    template.knowledgeSections().stream().filter(section -> !"contracts".equals(section.code()))
        .filter(section -> overlaps(section.name(), step.title()) || overlaps(section.name(), originalTitle))
        .map(section -> section.code()).forEach(relatedSections::add);
    return new StageFacts(projectId, project.information().name(), project.information().status().name(),
        project.template().name(), facts, plan.version(), plan.historical(), step, owner,
        phaseGuides(project.template()).get(stepId), List.copyOf(relatedSections), previous == null ? null : previous.title(), previous == null ? null : previous.state());
  }
  private static boolean overlaps(String section, String phase) {
    var points = phase.codePoints().toArray();
    for (int i = 0; i + 1 < points.length; i++)
      if (Character.isLetterOrDigit(points[i]) && Character.isLetterOrDigit(points[i+1]) && section.contains(new String(points, i, 2))) return true;
    return false;
  }
  private Plan initial(Project p) {
    var steps=new ArrayList<Step>();int index=0;
    for(var phase:p.template().phases()) steps.add(new Step("phase-"+(++index),phase,
        mailuo.workbench.business.projects.domain.ProjectPhaseGuidance.forPhase(p.template(),index-1),StepState.TODO,p.information().ownerId(),null,null,null,null));
    return new Plan(p.id(),0,false,steps,null,null);
  }
  public List<LinkedProgress> forContract(Actor actor, String contractId) {
    var linked = projects.confirmedProjects(actor, contractId);
    var saved = store.findAll(linked.stream().map(Project::id).toList());
    return linked.stream().map(project -> {
      var plan = saved.get(project.id());
      var facts = progress(plan == null ? initial(project) : plan);
      return new LinkedProgress(project.id(), project.information().name(), project.information().status(),
          facts.state(), facts.percent(), facts.next() == null ? null : facts.next().title());
    }).toList();
  }
  public List<ContractProgressFact> confirmedProgressForConversation(Actor actor, String contractId) {
    var linked = projects.confirmedProjectsForConversation(actor, contractId);
    var plans = store.findAll(linked.stream().map(Project::id).toList());
    return linked.stream().map(project -> {
      var plan = plans.get(project.id());
      var saved = plan != null && plan.version() > 0 && !plan.steps().isEmpty();
      var facts = saved ? progress(plan) : null;
      var stages = saved ? plan.steps().stream()
          .map(step -> new StageProgress(step.title(), step.state(), step.plannedOn(), step.completedOn())).toList()
          : List.<StageProgress>of();
      return new ContractProgressFact(project.id(), project.information().name(), reportedPercents(project), project.updatedAt(),
          saved ? facts.percent() : null, saved ? facts.state() : null, stages, saved ? plan.updatedAt() : null);
    }).toList();
  }

  public record ActiveProject(String id, String name, boolean inferredFirstSave, String stage, StepState state,
                              List<ContractLink> confirmedLinks) {}
  public record LatestActivity(Instant savedAt, int tied, List<ActiveProject> projects, boolean hasVisibleProjects, int undated) {}

  /** Orders only saved execution records with work evidence. Historical backfills have no live activity timestamp. */
  public LatestActivity latestActivity(Actor actor) {
    Instant latest = null;
    int tied = 0, undated = 0;
    record Candidate(String id, boolean inferredFirstSave, Step step) {}
    var candidates = new ArrayList<Candidate>();
    try (var plans = store.savedPlans()) {
      var cursor = plans.iterator();
      while (cursor.hasNext()) {
        var plan = cursor.next();
        if (plan.version() < 1 || plan.historical()) continue;
        Instant activityAt = knownActivityAt(plan);
        if (latest != null && activityAt != null && activityAt.isBefore(latest)) continue;
        var working = plan.steps().stream().filter(ExecuteProjects::showsWork).findFirst();
        if (working.isEmpty()) continue;
        Project project;
        try { project = projects.requireReadable(actor, plan.projectId()); }
        catch (ProjectReferences.Missing | AccessDenied hidden) { continue; }
        if (activityAt == null) { undated++; continue; }
        if (!activityAt.equals(latest)) {
          latest = activityAt;
          candidates.clear();
          tied = 0;
        }
        tied++;
        if (candidates.size() < 5) candidates.add(new Candidate(project.id(), plan.lastActivityAt() == null, working.get()));
      }
    }
    var winners = candidates.stream().map(candidate -> {
      var project = projects.forConversation(actor, candidate.id());
      var confirmed = project.contracts().stream()
          .filter(link -> link.confirmedAt() != null && link.confirmedBy() != null && !link.confirmedBy().isBlank()).toList();
      return new ActiveProject(project.id(), project.information().name(), candidate.inferredFirstSave(),
          candidate.step().title(), candidate.step().state(), confirmed);
    }).toList();
    return new LatestActivity(latest, tied, winners, !winners.isEmpty() || undated > 0 || projects.hasReadableProject(actor), undated);
  }

  private static boolean showsWork(Step step) {
    return step.state() == StepState.IN_PROGRESS || step.state() == StepState.BLOCKED || step.state() == StepState.DONE
        || step.evidence() != null && !step.evidence().isBlank();
  }

  private static Instant knownActivityAt(Plan plan) {
    if (plan.historical()) return null;
    if (plan.lastActivityAt() != null) return plan.lastActivityAt();
    // The unsaved template has no work evidence. In an old first revision the save introduced that evidence.
    return plan.version() == 1 && plan.steps().stream().anyMatch(ExecuteProjects::showsWork) ? plan.updatedAt() : null;
  }

  private Plan revisedPlan(Plan current, boolean historical, List<Step> steps, Actor actor) {
    var now = clock.instant();
    Instant activity = null;
    if (!historical) {
      var original = new HashMap<String,Step>();
      current.steps().forEach(s -> original.put(s.id(), s));
      boolean worked = steps.stream().anyMatch(s -> executionChanged(original.get(s.id()), s));
      activity = worked ? now : knownActivityAt(current);
    }
    return new Plan(current.projectId(), current.version() + 1, historical, steps, actor.employeeId(), now, activity);
  }

  private static boolean executionChanged(Step previous, Step next) {
    if (previous == null) return showsWork(next);
    if (!showsWork(previous) && !showsWork(next)) return false;
    return previous.state() != next.state() || !Objects.equals(previous.completedOn(), next.completedOn())
        || !Objects.equals(previous.evidence(), next.evidence()) || !Objects.equals(previous.note(), next.note())
        || !Objects.equals(previous.progressPercent(), next.progressPercent());
  }

  private static final Pattern PERCENT_FIELD = Pattern.compile(
      "(?:项目)?(?:整体|总体)?(?:进度(?:百分比)?|完成率|完成百分比)(?:[（(]%[）)])?");
  private static final Pattern PERCENT_VALUE = Pattern.compile("([0-9]{1,3}(?:\\.[0-9]{1,6})?)\\s*(%)?");

  private static List<ReportedPercent> reportedPercents(Project project) {
    var entered = new ArrayList<ReportedPercent>();
    var info = project.information();
    Stream.concat(project.template().fields().stream(), info.customFields().stream()).forEach(field -> {
      String label = field.label().strip().replace('％', '%');
      String value = info.values().get(field.code());
      if (!PERCENT_FIELD.matcher(label).matches() || value == null) return;
      var match = PERCENT_VALUE.matcher(value.strip().replace('％', '%'));
      if (!match.matches() || match.group(2) == null && !label.contains("%") && !label.contains("百分比")) return;
      var number = new BigDecimal(match.group(1));
      if (number.compareTo(BigDecimal.valueOf(100)) <= 0)
        entered.add(new ReportedPercent(field.label(), number.stripTrailingZeros().toPlainString()));
    });
    return List.copyOf(entered);
  }
  record Progress(String state, int percent, Step next) {}
  static Progress progress(Plan plan) {
    long done=plan.steps().stream().filter(s->terminal(s.state())).count();
    String state=done==plan.steps().size()?"COMPLETED":plan.steps().stream().anyMatch(s->s.state()==StepState.BLOCKED)?"BLOCKED"
        :plan.steps().stream().anyMatch(s->s.state()!=StepState.TODO)?"IN_PROGRESS":"NOT_STARTED";
    var next=plan.steps().stream().filter(s->!terminal(s.state())).findFirst().orElse(null);
    return new Progress(state, plan.steps().isEmpty() ? 0 : (int)(done*100/plan.steps().size()), next);
  }
  private View view(Actor actor,Project p,Plan plan) {
    var facts = progress(plan);
    return new View(plan,facts.state(),facts.percent(),facts.next() == null ? null : facts.next().id(),
        access.permits(actor,"projects.manage",p.information().organizationId(),p.information().ownerId()), phaseGuides(p.template()));
  }
  private static boolean terminal(StepState state) { return state==StepState.DONE||state==StepState.SKIPPED; }
  private String text(String value,int max,String label) {
    if(value==null||value.isBlank())return null;
    if(value.length()>max||value.indexOf('\0')>=0)throw new IllegalArgumentException(label+"过长或包含无效字符");return value.strip();
  }
  private String date(String value) {
    if(value==null||value.isBlank())return null;
    try{if(!LocalDate.parse(value).toString().equals(value))throw new DateTimeException("date");return value;}
    catch(DateTimeException invalid){throw new IllegalArgumentException("请使用有效的YYYY-MM-DD日期");}
  }
  private void validateNoteId(String requestId) {
    if (requestId == null || !requestId.matches("[a-zA-Z0-9_-]{1,128}"))
      throw new IllegalArgumentException("阶段备注请求编号无效");
  }
  public Optional<NoteReceipt> noteReceipt(Actor actor, String id, String stepId, String requestId) {
    projects.requireReadable(actor, id);
    validateNoteId(requestId);
    return store.note(id, requestId).filter(note -> note.employeeId().equals(actor.employeeId())
        && note.receipt().stepId().equals(stepId)).map(ConfirmedNote::receipt);
  }
  private String hash(String note) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(note.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException unavailable) {
      throw new AssertionError(unavailable);
    }
  }
  private NoteReceipt replay(ConfirmedNote saved, Actor actor, String stepId, long expected, String noteHash) {
    var receipt = saved.receipt();
    if (!actor.employeeId().equals(saved.employeeId()) || !stepId.equals(receipt.stepId())
        || receipt.version() - 1 != expected || !noteHash.equals(saved.noteHash()))
      throw new IllegalStateException("该确认编号已用于其他备注，请重新核对");
    return receipt;
  }
  public NoteReceipt appendNote(Actor actor, String id, String stepId, AppendNote input) {
    var project = projects.requireReadable(actor, id);
    access.require(actor, "projects.manage", project.information().organizationId(), project.information().ownerId());
    validateNoteId(input.requestId());
    if (input.version() == null || input.version() < 0) throw new IllegalArgumentException("需要执行计划当前版本");
    String note = text(input.note(), 3000, "阶段备注");
    if (note == null) throw new IllegalArgumentException("请填写要追加的阶段备注");
    String noteHash = hash(note);
    var current = currentPlan(project);
    var saved = store.note(id, input.requestId());
    if (saved.isPresent()) return replay(saved.get(), actor, stepId, input.version(), noteHash);
    if (project.information().status() == Status.ARCHIVED) throw new IllegalStateException("项目已归档，无法追加备注");
    if (current.version() != input.version()) throw new IllegalStateException("执行计划已有更新，请重新核对阶段和备注");
    var steps = new ArrayList<>(current.steps());
    var stage = steps.stream().filter(s -> s.id().equals(stepId)).findFirst()
        .orElseThrow(() -> new IllegalArgumentException("阶段已变更，请重新选择"));
    String combined = stage.note() == null || stage.note().isEmpty() ? note : stage.note() + "\n" + note;
    if (combined.length() > 3000) throw new IllegalArgumentException("追加后的阶段说明超过3000字，请缩短备注");
    steps.set(steps.indexOf(stage), new Step(stage.id(), stage.title(), stage.guidance(), stage.state(), stage.ownerId(),
        stage.plannedOn(), stage.completedOn(), stage.evidence(), combined, stage.progressPercent()));
    var updated = revisedPlan(current, current.historical(), steps, actor);
    var receipt = new NoteReceipt(input.requestId(), id, stepId, stage.title(), updated.version());
    if (store.saveWithNote(updated, current.version(), new ConfirmedNote(actor.employeeId(), noteHash, receipt))) return receipt;
    return store.note(id, input.requestId()).map(prior -> replay(prior, actor, stepId, input.version(), noteHash))
        .orElseThrow(() -> new IllegalStateException("执行计划已有更新，请重新核对阶段和备注"));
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
      steps.add(new Step(step.id(),title,text(step.guidance(),2000,"阶段引导"),step.state(),step.ownerId(),planned,completed,evidence,note,step.progressPercent()));
    }
    var originalIds=current.steps().stream().map(Step::id).toList();
    if(!ids.containsAll(originalIds))throw new IllegalArgumentException("已有阶段不能直接移除，可填写理由后标记跳过");
    if(!steps.stream().limit(originalIds.size()).map(Step::id).toList().equals(originalIds))throw new IllegalArgumentException("已有阶段顺序不能悄悄重排");
    var updated = revisedPlan(current, input.historical(), steps, actor);
    if(!store.save(updated,current.version()))throw new IllegalStateException("执行计划已有更新，请刷新");
    return view(actor,project,updated);
  }
}
