package mailuo.workbench.business.projects.port.out;
import java.util.Optional;
import java.util.List;
import java.util.Map;
import mailuo.workbench.business.projects.api.ProjectExecution.Plan;
import mailuo.workbench.business.projects.api.ProjectExecution.NoteReceipt;
public interface ProjectExecutionStore {
  record ConfirmedNote(String employeeId, String noteHash, NoteReceipt receipt) {}
  Optional<Plan> find(String projectId);
  List<String> assignedAfter(String employeeId, String after, int limit);
  Map<String, Plan> findAll(List<String> projectIds);
  java.util.stream.Stream<Plan> savedPlans();
  boolean save(Plan plan, long expected);
  Optional<ConfirmedNote> note(String projectId, String requestId);
  boolean saveWithNote(Plan plan, long expected, ConfirmedNote confirmation);
}
