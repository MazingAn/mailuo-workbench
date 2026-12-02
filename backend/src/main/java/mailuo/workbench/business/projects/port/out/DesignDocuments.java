package mailuo.workbench.business.projects.port.out;

import java.util.Optional;
import java.util.List;
import mailuo.workbench.business.projects.api.ProjectDesign.RecentTopic;
import mailuo.workbench.business.projects.api.ProjectDesign.TopicTurn;
import mailuo.workbench.business.projects.api.ProjectDesign.Document;

public interface DesignDocuments {
  List<RecentTopic> recentTopics(String employee);
  List<TopicTurn> topic(String project, String employee, String mode);
  void appendTurn(String project, String employee, String mode, TopicTurn turn);
  Optional<Document> current(String projectId);
  Optional<Document> revision(String projectId, long version);
  boolean append(String projectId, Document revision);
}
