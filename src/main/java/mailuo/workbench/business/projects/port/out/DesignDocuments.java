package mailuo.workbench.business.projects.port.out;

import java.util.Optional;
import mailuo.workbench.business.projects.api.ProjectDesign.Document;

public interface DesignDocuments {
  Optional<Document> current(String projectId);
  Optional<Document> revision(String projectId, long version);
  boolean append(String projectId, Document revision);
}
