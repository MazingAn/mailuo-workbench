package mailuo.workbench.business.contracts.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import mailuo.workbench.business.contracts.api.ContractFile.State;
import mailuo.workbench.business.contracts.api.ContractFollowUp.Actual;
import mailuo.workbench.business.contracts.api.ContractFollowUp.Planned;

public interface ContractFollowUpStore {
  record TaskLink(String taskId, String period) {}
  record TaskNode(String taskId, String contractId, String nodeId) {}
  record NodeDates(Actual actual, Planned planned, long version) {
    public static final NodeDates EMPTY = new NodeDates(null, null, 0);
  }
  List<State> activeAfter(String cursor, int limit);
  List<String> pendingRemovalAfter(String cursor, int limit);
  boolean isDeleted(String contractId);
  void finishRemoval(String contractId);
  Map<String, NodeDates> dates(String contractId);
  boolean recordActual(String contractId, String nodeId, Actual actual, String employee, Instant at, long observedVersion);
  boolean recordPlan(String contractId, String nodeId, Planned planned, String employee, Instant at, long observedVersion,
                     boolean actionable);
  Map<String, TaskLink> tasks(String contractId);
  List<TaskNode> taskNodes(java.util.Set<String> taskIds);
  void linkTask(String contractId, String nodeId, TaskLink task);
  java.util.Optional<String> contractForTask(String taskId);
}
