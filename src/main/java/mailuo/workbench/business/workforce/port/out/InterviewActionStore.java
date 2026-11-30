package mailuo.workbench.business.workforce.port.out;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/** One confirmation reserves the identities of all three business records before the first write. */
public interface InterviewActionStore {
  record Plan(String signature, String customerId, String companyId, String contactId, boolean newContact,
              String contactOrg, String taskId, String taskOrg, String interviewRequest, String interviewId) {}
  record InterviewTask(String taskId, String customerId, String interviewId, String subject) {}

  List<InterviewTask> confirmedForTasks(Set<String> taskIds);
  Optional<Plan> find(String employee, String request);
  Optional<Plan> confirmedInterview(String employee, String customerId, String interviewId);
  Plan reserve(String employee, String request, Plan proposed);
  void finish(String employee, String request, String interviewId);
}
