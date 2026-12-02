package mailuo.workbench.bootstrap.wiring;

import com.mongodb.client.MongoDatabase;
import java.time.Clock;
import mailuo.workbench.business.knowledge.application.ProjectMaterialsService;
import mailuo.workbench.business.projects.adapter.out.mongo.MongoGovernanceJournal;
import mailuo.workbench.business.projects.application.*;
import mailuo.workbench.business.projects.port.out.GovernanceJournal;
import mailuo.workbench.platform.directory.api.DirectoryRoster;
import mailuo.workbench.platform.task.api.ProjectTaskAssignments;
import org.springframework.context.annotation.*;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods=false)
public class ProjectGovernanceConfiguration {
  @Bean MongoGovernanceJournal governanceJournal(MongoDatabase db, JsonMapper json) {
    return new MongoGovernanceJournal(db, json);
  }
  @Bean GovernProjects governProjects(Projects projects, ExecuteProjects execution, GovernanceJournal journal,
      ProjectMaterialsService materials, DirectoryRoster directory, ProjectTaskAssignments tasks, Clock clock) {
    return new GovernProjects(projects, execution, journal, materials::visibleIds, directory, tasks, clock);
  }
}
