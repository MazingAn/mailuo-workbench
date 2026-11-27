package mailuo.workbench.business.projects.api;

import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.business.projects.api.ProjectFile.Template;

/** 其他模块仅通过当前请求的权限读取项目，不因引用获得项目权限。 */
@FunctionalInterface
public interface ProjectReferences {
  record Scope(String id, String organizationId, String ownerId, Template template) {}
  Scope requireReadableScope(Actor actor, String projectId);
  final class Missing extends RuntimeException {}
}
