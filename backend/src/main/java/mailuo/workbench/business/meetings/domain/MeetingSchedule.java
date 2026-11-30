package mailuo.workbench.business.meetings.domain;

import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import mailuo.workbench.business.meetings.api.MeetingFile.Slot;
import mailuo.workbench.platform.task.api.MeetingWorkItems.Load;

public final class MeetingSchedule {
  private MeetingSchedule() {}
  public record Span(Instant start, Instant end) {}
  private record Candidate(Instant start, Instant end, long near, long sameDay) {}
  public static List<Slot> recommend(Instant from, Instant to, int minutes, ZoneId zone,
                                    List<Span> busy, Load work) {
    if (minutes < 15 || minutes > 480) throw new IllegalArgumentException("时长应为 15 至 480 分钟");
    var first = from.atZone(zone).truncatedTo(ChronoUnit.MINUTES);
    if (first.toInstant().isBefore(from)) first = first.plusMinutes(1);
    first = first.plusMinutes((15 - first.getMinute() % 15) % 15);
    var choices = new ArrayList<Candidate>();
    for (var at = first; !at.plusMinutes(minutes).toInstant().isAfter(to); at = at.plusMinutes(15)) {
      var start = at.toInstant();
      var end = at.plusMinutes(minutes).toInstant();
      var localEnd = end.atZone(zone);
      if (at.getDayOfWeek().getValue() > 5 || at.getHour() < 9
          || !at.toLocalDate().equals(localEnd.toLocalDate()) || localEnd.toLocalTime().isAfter(LocalTime.of(18, 0))) continue;
      if (busy.stream().anyMatch(b -> start.isBefore(b.end) && end.isAfter(b.start))) continue;
      long near = work.deadlines().stream().filter(d -> !d.isBefore(start.minusSeconds(3600))
          && !d.isAfter(end.plusSeconds(3600))).count();
      var day = at.toLocalDate();
      long sameDay = work.deadlines().stream().filter(d -> d.atZone(zone).toLocalDate().equals(day)).count();
      choices.add(new Candidate(start, end, near, sameDay));
    }
    choices.sort(Comparator.comparingLong(Candidate::near).thenComparingLong(Candidate::sameDay)
        .thenComparing(Candidate::start));
    var slots = new ArrayList<Slot>();
    for (var c : choices) {
      if (slots.stream().anyMatch(s -> c.start.isBefore(s.endAt()) && c.end.isAfter(s.startAt()))) continue;
      var reason = "参会人在工作台会议日历均有空档，前后一小时有 " + c.near + " 项待办到期";
      slots.add(new Slot(c.start, c.end, reason));
      if (slots.size() == 3) break;
    }
    return List.copyOf(slots);
  }
}
