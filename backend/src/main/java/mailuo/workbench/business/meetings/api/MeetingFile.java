package mailuo.workbench.business.meetings.api;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public final class MeetingFile {
  private MeetingFile() {}
  public enum Status { SCHEDULED, IN_PROGRESS, DRAFT, CONFIRMING, CONFIRMED }
  public record Person(String id, String name) {}
  public record Material(String title, String url) {}
  public record PlanRequest(String topic, List<String> participantIds, Instant from, Instant to,
                            int durationMinutes, List<Material> materials) {}
  public record Slot(Instant startAt, Instant endAt, String reason) {}
  public record CalendarBlock(String id, String title, Instant startAt, Instant endAt) {}
  public record Plan(List<Slot> slots, List<String> agenda, String calendarSource, String taskSource, String agendaNotice) {}
  public record Create(String requestId, String topic, List<String> participantIds, Instant startAt,
                       Instant endAt, List<String> agenda, List<Material> materials, String location) {}
  public record Append(String id, String text, String speaker, String speakerGroupId) {
    public Append(String id, String text, String speaker) { this(id, text, speaker, null); }
  }
  public record SpeakerGroup(String id, String label, String participantId, long revision) {}
  public record SpeakerBinding(String speakerGroupId, String participantId, Long expectedRevision) {}
  public record Segment(String id, String text, String speaker, Instant recordedAt, String recordedBy,
                        Boolean highlighted, String speakerGroupId) {
    public Segment(String id,String text,String speaker,Instant recordedAt,String recordedBy) {
      this(id,text,speaker,recordedAt,recordedBy,false,null);
    }
    public Segment withSpeaker(String display) {
      return new Segment(id,text,display,recordedAt,recordedBy,highlighted,speakerGroupId);
    }
    public Segment withHighlight(boolean value) {
      return new Segment(id,text,speaker,recordedAt,recordedBy,value,speakerGroupId);
    }
  }
  public record Highlight(String segmentId, Boolean marked) {}
  public record Insights(List<String> keywords, List<String> commitments) {}
  public record Action(String id, String title, String ownerId, LocalDate dueOn) {
    public Action(String id, String title, String ownerId) { this(id, title, ownerId, null); }
    public Action {
      if (dueOn != null && (dueOn.getYear() < 1 || dueOn.getYear() > 9999))
        throw new IllegalArgumentException("截止日期年份无效");
    }
  }
  public record Minutes(String summary, List<String> decisions, List<Action> actions, Instant generatedAt, java.util.Map<String,String> sources) {
    public Minutes { sources = sources == null ? java.util.Map.of() : java.util.Map.copyOf(sources); }
    public Minutes(String summary,List<String> decisions,List<Action> actions,Instant generatedAt) {
      this(summary,decisions,actions,generatedAt,java.util.Map.of());
    }
  }
  public record Confirmation(List<Action> actions, Long expectedVersion) {
    public Confirmation(List<Action> actions) { this(actions,null); }
  }
  public record TaskReceipt(String actionId, String taskId, String title, String ownerId, LocalDate dueOn) {}
  public record TaskSource(String meetingId, String topic) {}
  public record PublishedMinutes(String meetingId, String topic, Instant startAt, String summary, int myTasks) {}
  public record Meeting(String id, String topic, String hostId, List<String> participantIds,
                        List<Person> participants, boolean canConfirm, Instant startAt, Instant endAt,
                        List<String> agenda, List<Material> materials, List<Segment> segments, Minutes minutes,
                        List<TaskReceipt> tasks, Status status, long version, String location,
                        List<SpeakerGroup> speakerGroups, boolean canBindSpeakers) {}
}
