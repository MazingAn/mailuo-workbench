package mailuo.workbench.platform.directory.port.out;

import java.util.List;
import mailuo.workbench.platform.directory.domain.EmployeeAssessment;

public interface AssessmentStore {
  void record(EmployeeAssessment assessment);

  List<EmployeeAssessment> forPerson(String personId);
}
