package mailuo.workbench.business.meetings.application;

import static mailuo.workbench.business.meetings.domain.MeetingChecks.*;
import static mailuo.workbench.business.meetings.api.MeetingFile.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import mailuo.workbench.ai.modelgateway.api.ModelExecution;
import mailuo.workbench.business.meetings.domain.MeetingRecord;
import mailuo.workbench.business.meetings.domain.MeetingRecord.Assignment;
import mailuo.workbench.business.meetings.domain.MeetingSchedule;
import mailuo.workbench.business.meetings.port.out.*;
import mailuo.workbench.platform.identity.api.*;
import mailuo.workbench.platform.task.api.MeetingWorkItems;

public final class SmartMeetings {
  public static final class Missing extends RuntimeException {}
  private final MeetingStore store;
  private final MeetingPeople people;
  private final MeetingWorkItems tasks;
  private final MeetingAnalyst analyst;
  private final ResourceAccess access;
  private final Clock clock;
  public SmartMeetings(MeetingStore store, MeetingPeople people, MeetingWorkItems tasks,
      MeetingAnalyst analyst, ResourceAccess access, Clock clock) {
    this.store = store; this.people = people; this.tasks = tasks; this.analyst = analyst; this.access = access; this.clock = clock;
  }
  private MeetingPeople.Employee active(String id) {
    return people.active(id).orElseThrow(() -> new IllegalArgumentException("请选择在职的参会人"));
  }
  public List<Person> participants(Actor actor, String query) {
    active(actor.employeeId());
    String q = query == null ? "" : query.strip();
    if (q.length() > 160) throw new IllegalArgumentException("查询文字过长");
    return people.search(q);
  }
  private List<Person> members(Actor actor, List<String> invited) {
    var ids = new LinkedHashSet<String>();
    ids.add(actor.employeeId());
    ids.addAll(lines(invited, "参会人", 100, 256));
    return ids.stream().map(this::active).map(MeetingPeople.Employee::person).toList();
  }
  private MeetingRecord member(Actor actor, String id) {
    var meeting = store.find(id).orElseThrow(Missing::new);
    if (!meeting.memberIds().contains(actor.employeeId())) throw new Missing();
    return meeting;
  }
  private boolean canConfirm(Actor actor, MeetingRecord meeting) {
    if (meeting.hostId().equals(actor.employeeId())) return true;
    var org = people.active(meeting.hostId()).map(MeetingPeople.Employee::organizationId).orElse(null);
    return access.permits(actor, "meetings.confirm", org, meeting.hostId());
  }
  private MeetingRecord manager(Actor actor, String id) {
    var meeting = member(actor, id);
    if (!canConfirm(actor, meeting)) throw new AccessDenied();
    return meeting;
  }
  private Meeting view(Actor actor, MeetingRecord meeting) {
    return meeting.view(canConfirm(actor, meeting),meeting.hostId().equals(actor.employeeId()));
  }
  public Meeting read(Actor actor, String id) { return view(actor, member(actor, id)); }
  public TaskSource taskSource(Actor actor, String taskId) {
    return store.confirmedTaskSource(text(taskId, "任务编号", 256), actor.employeeId()).orElseThrow(Missing::new);
  }
  public List<CalendarBlock> calendar(Actor actor, Instant from, Instant to) {
    window(from, to, Duration.ofDays(366));
    return store.calendar(actor.employeeId(), from, to);
  }
  public CalendarBlock addBlock(Actor actor, CalendarBlock block) {
    active(actor.employeeId());
    window(block.startAt(), block.endAt(), Duration.ofDays(366));
    var title = block.title() == null || block.title().isBlank() ? "个人忙时" : text(block.title(), "日历事项", 160);
    return store.addBlock(actor.employeeId(), new CalendarBlock(text(block.id(), "日历编号", 160), title, block.startAt(), block.endAt()));
  }
  public void removeBlock(Actor actor, String id) { store.removeBlock(actor.employeeId(), text(id, "日历编号", 160)); }
  public List<PublishedMinutes> publishedToMe(Actor actor) {
    return store.recentMinutes(actor.employeeId());
  }
  public List<Meeting> listMine(Actor actor, int offset, int limit) {
    if (offset < 0 || limit < 1 || limit > 100) throw new IllegalArgumentException("会议分页无效");
    return store.forMember(actor.employeeId(), offset, limit).stream().map(m -> view(actor, m)).toList();
  }
  public Plan plan(Actor actor, PlanRequest request) {
    var topic = text(request.topic(), "会议主题", 240);
    var materials = materials(request.materials());
    window(request.from(), request.to(), Duration.ofDays(31));
    var ids = members(actor, request.participantIds()).stream().map(Person::id).toList();
    var from = request.from().isBefore(clock.instant()) ? clock.instant() : request.from();
    var busy = store.busy(ids, from, request.to()).stream().map(s -> new MeetingSchedule.Span(s.start(), s.end())).toList();
    var load = tasks.workload(ids);
    var slots = MeetingSchedule.recommend(from, request.to(), request.durationMinutes(), clock.getZone(), busy, load);
    List<String> agenda;
    String notice = null;
    try { agenda = analyst.agenda(actor, topic, materials); }
    catch (ModelExecution.Blocked blocked) {
      if (blocked.reason() != ModelExecution.Block.DAILY_QUOTA) throw blocked;
      agenda = List.of();
      notice = blocked.getMessage() + " 可选择空档并手动填写议程。";
    }
    return new Plan(slots, agenda, "工作台会议日历及参会人的个人忙时（周一至周五 09:00–18:00）",
        "工作台未完成待办共 " + load.open() + " 项，按到期时间排序空档；未指定到期的待办仅计入负载", notice);
  }
  private static String stableId(String namespace, String key) {
    return UUID.nameUUIDFromBytes((namespace.length() + ":" + namespace + key).getBytes(StandardCharsets.UTF_8)).toString();
  }
  public Meeting create(Actor actor, Create request) {
    var id = stableId(actor.employeeId(), text(request.requestId(), "会议创建请求编号", 160));
    var topic = text(request.topic(), "会议主题", 240);
    var ids = new LinkedHashSet<String>(); ids.add(actor.employeeId()); ids.addAll(lines(request.participantIds(), "参会人", 100, 256));
    var agenda = lines(request.agenda(), "议程", 40, 500);
    if (agenda.isEmpty()) throw new IllegalArgumentException("会议至少需要一项议程");
    var material = materials(request.materials());
    window(request.startAt(), request.endAt(), Duration.ofHours(12));
    var location = request.location() == null || request.location().isBlank() ? null : text(request.location(),"会议地点",400);
    var prior = store.find(id);
    if (prior.isPresent()) {
      var m = prior.get();
      if (m.topic().equals(topic) && new HashSet<>(m.memberIds()).equals(ids)
          && m.startAt().equals(request.startAt()) && m.endAt().equals(request.endAt())
          && m.agenda().equals(agenda) && m.materials().equals(material) && Objects.equals(m.location(),location)) return view(actor, m);
      throw new IllegalStateException("相同会议创建编号已用于其他内容");
    }
    var members = members(actor, request.participantIds());
    if (!store.busy(List.copyOf(ids), request.startAt(), request.endAt()).isEmpty())
      throw new IllegalStateException("参会人该时间已有会议或个人日历占用，请重新排期");
    var meeting = new MeetingRecord(id, topic, actor.employeeId(), members, request.startAt(), request.endAt(),
        agenda, material, List.of(), null, Status.SCHEDULED, 1, null, List.of(),location);
    if (!store.save(meeting, 0)) throw conflict();
    return view(actor, meeting);
  }
  public Meeting append(Actor actor, String id, Append input) {
    var segmentId = text(input.id(), "转写片段编号", 160);
    var words = text(input.text(), "转写正文", 8000);
    var groupId = input.speakerGroupId() == null ? null : speakerGroupId(input.speakerGroupId());
    var speaker = groupId != null || input.speaker() == null || input.speaker().isBlank() ? "" : text(input.speaker(), "发言人", 160);
    for (int attempt = 0; attempt < 16; attempt++) {
      var m = member(actor, id);
      var existing = m.segments().stream().filter(s -> s.id().equals(segmentId)).findFirst();
      if (existing.isPresent()) {
        var s = existing.get();
        if (s.text().equals(words) && Objects.equals(s.speakerGroupId(),groupId)
            && (groupId != null || s.speaker().equals(speaker)) && s.recordedBy().equals(actor.employeeId())) return view(actor, m);
        throw new IllegalStateException("同一片段编号已用于其他转写");
      }
      if (m.minutes() != null) throw new IllegalStateException("会议纪要已生成，不能继续追加转写");
      if (m.segments().size() >= 4000 || m.segments().stream().mapToInt(s -> s.text().length()).sum() + words.length() > 240000)
        throw new IllegalArgumentException("本次会议的转写容量已满");
      var transcript = new ArrayList<>(m.segments());
      var groups = new ArrayList<>(m.speakerGroups());
      var label = speaker;
      if (groupId != null) {
        var group = groups.stream().filter(g -> g.id().equals(groupId)).findFirst();
        label = group.map(SpeakerGroup::label).orElse("发言人 " + (groups.size() + 1));
        if (group.isEmpty()) groups.add(new SpeakerGroup(groupId,label,null,0));
      }
      transcript.add(new Segment(segmentId, words, label, clock.instant(), actor.employeeId(),false,groupId));
      var next = m.update(Status.IN_PROGRESS, List.copyOf(transcript), null, null, List.of(),groups);
      if (store.save(next, m.version())) return view(actor, next);
    }
    throw conflict();
  }
  private static String speakerGroupId(String value) {
    if (value == null || !value.matches("[a-zA-Z0-9_-]{1,128}")) throw new IllegalArgumentException("声组编号格式无效");
    return value;
  }
  public Meeting bindSpeaker(Actor actor, String id, SpeakerBinding input) {
    var groupId = speakerGroupId(input.speakerGroupId());
    var person = input.participantId() == null ? null : text(input.participantId(),"参会人",256);
    if (input.expectedRevision() == null || input.expectedRevision() < 0) throw new IllegalArgumentException("缺少有效的声组版本");
    for (int attempt = 0; attempt < 16; attempt++) {
      var m = member(actor,id);
      if (!m.hostId().equals(actor.employeeId())) throw new AccessDenied();
      if (person != null && !m.memberIds().contains(person)) throw new IllegalArgumentException("只能绑定本场会议的参会人");
      var groups = new ArrayList<>(m.speakerGroups());
      var group = groups.stream().filter(g -> g.id().equals(groupId)).findFirst().orElseThrow(Missing::new);
      if (Objects.equals(person,group.participantId())) return view(actor,m);
      if (m.confirmedBy() != null) throw new IllegalStateException("会议纪要已签发或正在派发，发言归属已锁定；任务责任人调整请使用任务转派");
      if (input.expectedRevision() != group.revision()) throw conflict();
      groups.set(groups.indexOf(group),new SpeakerGroup(groupId,group.label(),person,group.revision()+1));
      // 摘要和待办都可能引用原发言人的承诺，丢弃整个未签发草稿，下次按新身份从原文提取。
      var next = m.update(Status.IN_PROGRESS,m.segments(),null,null,List.of(),groups);
      if (store.save(next,m.version())) return view(actor,next);
    }
    throw conflict();
  }
  public Meeting highlight(Actor actor, String id, Highlight input) {
    var target = text(input.segmentId(), "发言编号", 160);
    if (input.marked() == null) throw new IllegalArgumentException("缺少标记状态");
    for (int attempt = 0; attempt < 16; attempt++) {
      var m = member(actor, id);
      var segments = new ArrayList<>(m.segments());
      var s = segments.stream().filter(row -> row.id().equals(target)).findFirst().orElseThrow(Missing::new);
      if (Boolean.TRUE.equals(s.highlighted()) == input.marked()) return view(actor,m);
      segments.set(segments.indexOf(s), s.withHighlight(input.marked()));
      var next = m.update(m.status(),List.copyOf(segments),m.minutes(),m.confirmedBy(),m.assignments());
      if (store.save(next,m.version())) return view(actor,next);
    }
    throw conflict();
  }
  public Insights insights(Actor actor, String id) {
    var m = member(actor, id);
    if (m.segments().isEmpty()) return new Insights(List.of(), List.of());
    return analyst.insights(actor, m);
  }
  public Meeting minutes(Actor actor, String id) {
    var m = manager(actor, id);
    if (m.minutes() != null) return view(actor, m);
    if (m.segments().isEmpty()) throw new IllegalStateException("请先记录真实发言再生成纪要");
    var draft = analyst.minutes(actor, m);
    var next = m.update(Status.DRAFT, m.segments(), draft, null, List.of());
    if (store.save(next, m.version())) return view(actor, next);
    var latest = manager(actor, id);
    if (latest.minutes() != null) return view(actor, latest);
    throw new IllegalStateException("生成纪要时有新转写到达，请重新结束会议以纳入最新发言");
  }
  public Meeting confirm(Actor actor, String id, Confirmation input) {
    var m = manager(actor, id);
    if (m.minutes() == null) throw new IllegalStateException("请先生成纪要草稿");
    var actions = list(input.actions(), "确认任务", 100).stream().map(a -> new Action(
        text(a.id(), "待办来源编号", 160), text(a.title(), "任务名称", 240), text(a.ownerId(), "任务责任人", 256), a.dueOn())).toList();
    if (m.confirmedBy() != null) {
      if (!m.assignments().stream().map(Assignment::action).toList().equals(actions))
        throw new IllegalStateException("会议已按另一份清单确认，请刷新核对");
      if (m.status() == Status.CONFIRMED) return view(actor, m);
    } else {
      if ((!m.speakerGroups().isEmpty() || input.expectedVersion() != null)
          && !Objects.equals(input.expectedVersion(),m.version()))
        throw new IllegalStateException("会议草稿已更新，请刷新核对发言人与待办后再签发");
      var valid = m.minutes().actions().stream().map(Action::id).collect(java.util.stream.Collectors.toSet());
      var jobs = new ArrayList<Assignment>();
      for (var a : actions) {
        if (!valid.remove(a.id()) || !m.memberIds().contains(a.ownerId()))
          throw new IllegalArgumentException("请选择纪要内的待办和本次会议的参会人");
        var org = active(a.ownerId()).organizationId();
        if (org == null || org.isBlank()) throw new IllegalArgumentException("任务责任人缺少有效的主责部门");
        // 只指定日期的承诺在该自然日结束时到期，回执中保留日期精度。
        Instant dueAt = a.dueOn() == null ? null : a.dueOn().plusDays(1)
            .atStartOfDay(clock.getZone()).toInstant().minusMillis(1);
        jobs.add(new Assignment(a, org, MeetingWorkItems.PREFIX + stableId(id, a.id()), dueAt));
      }
      var reserved = m.update(Status.CONFIRMING, m.segments(), m.minutes(), actor.employeeId(), List.copyOf(jobs));
      if (!store.save(reserved, m.version())) return confirm(actor, id, input);
      m = reserved;
    }
    for (var job : m.assignments())
      tasks.deliver(job.taskId(), job.action().title(), m.confirmedBy(), job.action().ownerId(), job.organizationId(), job.dueAt());
    var next = m.update(Status.CONFIRMED, m.segments(), m.minutes(), m.confirmedBy(), m.assignments());
    if (store.save(next, m.version())) return view(actor, next);
    var saved = manager(actor, id);
    if (saved.status() == Status.CONFIRMED) return view(actor, saved);
    throw conflict();
  }
  private static IllegalStateException conflict() { return new IllegalStateException("会议已更新，请刷新后重试"); }
}
