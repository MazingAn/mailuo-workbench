package mailuo.workbench.business.knowledge.port.out;

import java.util.List;
import java.util.Optional;
import mailuo.workbench.business.knowledge.api.KnowledgeFile.Section;
import mailuo.workbench.business.knowledge.api.KnowledgeFile.SourceContract;
import mailuo.workbench.platform.identity.api.Actor;

public interface KnowledgeProjects {
  record Scope(String id, String organizationId, String ownerId, String templateId, int templateVersion, List<Section> sections) {}
  Scope requireReadable(Actor actor, String projectId);
  record LinkedProject(String id, String name, String organizationId, String ownerId) {}
  List<LinkedProject> confirmedForContract(Actor actor, String contractId);
  Optional<SourceContract> confirmedContract(Actor actor, String projectId, String contractId);
  default SourceContract requireConfirmedContract(Actor actor, String projectId, String contractId) {
    return confirmedContract(actor, projectId, contractId)
        .orElseThrow(() -> new IllegalArgumentException("项目与合同的关联已变更，请返回合同重新选择归档项目"));
  }
}
