package mailuo.workbench.business.knowledge.application;

import java.util.Set;
import mailuo.workbench.business.knowledge.port.out.KnowledgeProjects.Scope;
import mailuo.workbench.platform.identity.api.*;

/** 项目本身已通过范围核验后，裁决项目知识库的共享阅读、受保护阅读与维护。 */
public final class ProjectKnowledgeAccess {
  private final ResourceAccess permissions;
  private final SharedBusinessReader employees;
  private final ContentLabelPolicy labels;

  public ProjectKnowledgeAccess(ResourceAccess permissions, SharedBusinessReader employees, ContentLabelPolicy labels) {
    this.permissions = permissions;
    this.employees = employees;
    this.labels = labels;
  }

  public record Read(boolean explicit) {}

  public Read requireRead(Actor actor, Scope scope) {
    boolean explicit = permissions.permits(actor, "knowledge.read", scope.organizationId(), scope.ownerId());
    if (actor.superAdmin() && explicit) return new Read(true);
    if (!employees.activeEmployee(actor) || !explicit && actor.hasPermission("knowledge.read")) throw new AccessDenied();
    return new Read(explicit);
  }

  public boolean finance(Actor actor) {
    return labels.covers(actor, Set.of(ContentLabel.FINANCE));
  }

  public boolean canManage(Actor actor, String organization, String owner) {
    return permissions.permits(actor, "knowledge.read", organization, owner)
        && permissions.permits(actor, "knowledge.manage", organization, owner);
  }

  public void requireManage(Actor actor, Scope scope) {
    if (!canManage(actor, scope.organizationId(), scope.ownerId())) throw new AccessDenied();
  }
}
