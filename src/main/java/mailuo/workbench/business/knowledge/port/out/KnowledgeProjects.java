package mailuo.workbench.business.knowledge.port.out;

import java.util.List;
import mailuo.workbench.business.knowledge.api.KnowledgeFile.Section;
import mailuo.workbench.platform.identity.api.Actor;

public interface KnowledgeProjects {
  record Scope(String id, String organizationId, String ownerId, String templateId, int templateVersion, List<Section> sections) {}
  Scope requireReadable(Actor actor, String projectId);
}
