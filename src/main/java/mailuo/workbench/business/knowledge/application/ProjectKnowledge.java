package mailuo.workbench.business.knowledge.application;

import java.time.Clock;
import java.util.HashSet;
import mailuo.workbench.business.knowledge.api.KnowledgeFile.*;
import mailuo.workbench.business.knowledge.port.out.*;
import mailuo.workbench.platform.identity.api.*;

public final class ProjectKnowledge {
  private final KnowledgeProjects projects;
  private final KnowledgeStore store;
  private final ResourceAccess access;
  private final Clock clock;
  public ProjectKnowledge(KnowledgeProjects projects, KnowledgeStore store, ResourceAccess access, Clock clock) {
    this.projects = projects; this.store = store; this.access = access; this.clock = clock;
  }
  public Space open(Actor actor, String projectId) {
    var scope = projects.requireReadable(actor, projectId);
    access.require(actor, "knowledge.read", scope.organizationId(), scope.ownerId());
    return store.initialize(new Space("project:" + projectId, projectId, scope.templateId(), scope.templateVersion(),
        1, scope.sections(), actor.employeeId(), clock.instant()));
  }
  public Space layout(Actor actor, String projectId, Layout input) {
    var scope = projects.requireReadable(actor, projectId);
    access.require(actor, "knowledge.manage", scope.organizationId(), scope.ownerId());
    var current = open(actor, projectId);
    if (input.sections() == null || input.sections().isEmpty() || input.sections().size() > 100)
      throw new IllegalArgumentException("知识目录需要 1 至 100 个分区");
    var codes = new HashSet<String>();
    for (var section : input.sections()) {
      if (section.code() == null || !section.code().matches("[a-z][a-zA-Z0-9_]{0,63}") || !codes.add(section.code())
          || section.name() == null || section.name().isBlank() || section.name().length() > 120
          || section.guidance() != null && section.guidance().length() > 2000)
        throw new IllegalArgumentException("知识分区需要唯一编码、名称和有效的填写引导");
    }
    if (input.version() != current.version()) throw new IllegalStateException("知识目录已有更新");
    var updated = new Space(current.id(), projectId, current.templateId(), current.templateVersion(),
        current.version() + 1, input.sections(), current.initializedBy(), current.initializedAt());
    if (!store.replace(updated, input.version())) throw new IllegalStateException("知识目录已有更新");
    return updated;
  }
}
