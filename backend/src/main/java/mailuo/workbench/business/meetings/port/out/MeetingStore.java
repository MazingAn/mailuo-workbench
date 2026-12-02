package mailuo.workbench.business.meetings.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import mailuo.workbench.business.meetings.domain.MeetingRecord;
import mailuo.workbench.business.meetings.api.MeetingFile.CalendarBlock;
import mailuo.workbench.business.meetings.api.MeetingFile.TaskSource;

public interface MeetingStore {
  record Busy(Instant start, Instant end) {}
  Optional<MeetingRecord> find(String id);
  List<mailuo.workbench.business.meetings.api.MeetingFile.PublishedMinutes> recentMinutes(String member);
  Optional<TaskSource> confirmedTaskSource(String taskId, String member);
  List<MeetingRecord> forMember(String id, int offset, int limit);
  List<Busy> busy(List<String> people, Instant from, Instant to);
  boolean save(MeetingRecord record, long expected);
  List<CalendarBlock> calendar(String owner, Instant from, Instant to);
  CalendarBlock addBlock(String owner, CalendarBlock block);
  void removeBlock(String owner, String id);
}
