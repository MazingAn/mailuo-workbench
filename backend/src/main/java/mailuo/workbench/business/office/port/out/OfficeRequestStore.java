package mailuo.workbench.business.office.port.out;

import java.util.Optional;
import mailuo.workbench.business.office.api.OfficeRequest.Details;
import mailuo.workbench.platform.evidence.api.OriginalBlob;

public interface OfficeRequestStore {
  record Submission(String id, String employeeId, Details details, String filename, OriginalBlob original) {}
  Submission put(Submission submission);
  Optional<Submission> find(String id);
}
