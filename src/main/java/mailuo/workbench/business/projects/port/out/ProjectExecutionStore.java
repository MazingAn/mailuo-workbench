package mailuo.workbench.business.projects.port.out;
import java.util.Optional;
import mailuo.workbench.business.projects.api.ProjectExecution.Plan;
public interface ProjectExecutionStore {
  Optional<Plan> find(String projectId);
  boolean save(Plan plan, long expected);
}
