package mailuo.workbench.business.workrecords.port.out;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import mailuo.workbench.business.workrecords.api.WorkRecords.*;

public interface PersonalRecordsStore {
  List<Entry> weekAndObjectives(String owner, LocalDate start, LocalDate end);
  Optional<Entry> find(String owner, String id);
  boolean save(String owner, Entry next, long expected);
}
