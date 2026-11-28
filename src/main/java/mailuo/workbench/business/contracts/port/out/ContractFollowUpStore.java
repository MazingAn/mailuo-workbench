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
  List<State> activeAfter(String cursor, int limit);
  List<String> pendingRemovalAfter(String cursor, int limit);
  boolean isDeleted(String contractId);
  void finishRemoval(String contractId);
  Map<String, Actual> actuals(String contractId);
  void recordActual(String contractId, String nodeId, Actual actual, String employee, Instant at);
  Map<String, Planned> planned(String contractId);
  void recordPlan(String contractId, String nodeId, Planned planned, String employee, Instant at);
  Map<String, TaskLink> tasks(String contractId);
  List<TaskNode> taskNodes(java.util.Set<String> taskIds);
  void linkTask(String contractId, String nodeId, TaskLink task);
  java.util.Optional<String> contractForTask(String taskId);
}
