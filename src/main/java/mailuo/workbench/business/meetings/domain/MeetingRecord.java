package mailuo.workbench.business.meetings.domain;

import java.time.Instant;
import java.util.*;
import mailuo.workbench.business.meetings.api.MeetingFile.*;

public record MeetingRecord(String id, String topic, String hostId, List<Person> participants,
    Instant startAt, Instant endAt, List<String> agenda, List<Material> materials, List<Segment> segments,
    Minutes minutes, Status status, long version, String confirmedBy, List<Assignment> assignments, String location,
    List<SpeakerGroup> speakerGroups) {
  public MeetingRecord {
    speakerGroups = speakerGroups == null ? List.of() : List.copyOf(speakerGroups);
  }
  public MeetingRecord(String id, String topic, String hostId, List<Person> participants, Instant startAt, Instant endAt,
      List<String> agenda, List<Material> materials, List<Segment> segments, Minutes minutes, Status status, long version,
      String confirmedBy, List<Assignment> assignments, String location) {
    this(id,topic,hostId,participants,startAt,endAt,agenda,materials,segments,minutes,status,version,confirmedBy,
        assignments,location,List.of());
  }
  /** 先持久化确认人的完整指令，再按确定的任务编号投递；重试沿用当时选定的责任部门。 */
  public record Assignment(Action action, String organizationId, String taskId, Instant dueAt) {}
  public List<String> memberIds() { return participants.stream().map(Person::id).toList(); }
  public List<Segment> displayedSegments() {
    if (speakerGroups.isEmpty()) return segments;
    var people = new HashMap<String,String>();
    participants.forEach(p -> people.put(p.id(),p.name()));
    var names = new HashMap<String,String>();
    speakerGroups.forEach(g -> names.put(g.id(),people.getOrDefault(g.participantId(),g.label())));
    return segments.stream().map(s -> s.speakerGroupId() == null ? s :
        s.withSpeaker(names.getOrDefault(s.speakerGroupId(),s.speaker()))).toList();
  }
  public Meeting view(boolean canConfirm, boolean canBindSpeakers) {
    var receipts = status == Status.CONFIRMED ? assignments.stream().map(a ->
        new TaskReceipt(a.action.id(), a.taskId, a.action.title(), a.action.ownerId(), a.action.dueOn())).toList() : List.<TaskReceipt>of();
    var displayed = confirmedBy == null ? minutes : new Minutes(minutes.summary(), minutes.decisions(),
        assignments.stream().map(Assignment::action).toList(), minutes.generatedAt(),minutes.sources());
    return new Meeting(id, topic, hostId, memberIds(), participants, canConfirm, startAt, endAt, agenda, materials,
        displayedSegments(), displayed, receipts, status, version, location, speakerGroups, canBindSpeakers);
  }
  public MeetingRecord update(Status next, List<Segment> transcript, Minutes draft, String confirmer, List<Assignment> jobs) {
    return update(next,transcript,draft,confirmer,jobs,speakerGroups);
  }
  public MeetingRecord update(Status next, List<Segment> transcript, Minutes draft, String confirmer, List<Assignment> jobs,
      List<SpeakerGroup> groups) {
    return new MeetingRecord(id, topic, hostId, participants, startAt, endAt, agenda, materials, transcript, draft,
        next, version + 1, confirmer, jobs, location, groups);
  }
}
