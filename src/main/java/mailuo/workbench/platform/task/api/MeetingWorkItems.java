package mailuo.workbench.platform.task.api;

import java.time.Instant;
import java.util.List;

/** 会议用例核实参加资格及确认人。排期仅接收待办数量和到期时间，不能取得待办正文。 */
public interface MeetingWorkItems {
  String PREFIX = "meeting-action:";
  record Load(int open, List<Instant> deadlines) {}
  Load workload(List<String> employees);
  void deliver(String taskId, String title, String confirmedBy, String ownerId, String organizationId, Instant dueAt);
}
