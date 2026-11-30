package mailuo.workbench.business.knowledge.port.out;

import mailuo.workbench.business.knowledge.api.KnowledgeFile.Space;

public interface KnowledgeStore {
  Space initialize(Space proposed);
  boolean replace(Space space, long expected);
}
