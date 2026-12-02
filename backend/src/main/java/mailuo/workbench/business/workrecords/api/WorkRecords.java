package mailuo.workbench.business.workrecords.api;

import java.time.LocalDate;
import java.util.List;

public final class WorkRecords {
  private WorkRecords() {}
  public enum Kind { HOURS, GROWTH, OBJECTIVE, REPORT }
  public record KeyResult(String title, int progress) {}
  public record Input(long version, Kind kind, LocalDate day, String title, String body, Integer minutes,
                      String projectId, List<KeyResult> results) {}
  public record Entry(String id, long version, Kind kind, LocalDate day, String title, String body, Integer minutes,
                      String projectId, List<KeyResult> results) {}
  public record Week(LocalDate start, LocalDate end, List<Entry> hours, List<Entry> growth, List<Entry> objectives, Entry report) {}
  public record Draft(String body) {}
}
