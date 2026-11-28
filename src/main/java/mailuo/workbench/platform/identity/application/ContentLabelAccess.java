package mailuo.workbench.platform.identity.application;

import java.time.Clock;
import java.util.Set;
import mailuo.workbench.platform.identity.port.out.IdentityDirectory;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.ContentLabel;
import mailuo.workbench.platform.identity.api.ContentLabelPolicy;
import mailuo.workbench.platform.identity.api.ResourceAccess;
import mailuo.workbench.platform.identity.api.SharedBusinessReader;
import mailuo.workbench.platform.identity.domain.ContentLabelGrant;
import mailuo.workbench.platform.identity.domain.ContentLabelGrant.SubjectType;
import mailuo.workbench.platform.identity.port.out.ContentLabelStore;

public final class ContentLabelAccess implements ContentLabelPolicy, SharedBusinessReader {
  private final ContentLabelStore store;
  private final IdentityDirectory directory;
  private final ResourceAccess access;
  private final Clock clock;

  public ContentLabelAccess(ContentLabelStore store, IdentityDirectory directory, ResourceAccess access, Clock clock) {
    this.store = store;
    this.directory = directory;
    this.access = access;
    this.clock = clock;
  }

  @Override
  public boolean activeEmployee(Actor actor) {
    return actor != null && actor.employeeId() != null && directory.findPerson(actor.employeeId()).isPresent()
        && !directory.unavailableForWork(actor.employeeId());
  }

  public Set<ContentLabel> effective(Actor actor) {
    if (!activeEmployee(actor)) return Set.of();
    String personId = actor.employeeId();
    var departments = directory.departmentsAt(personId, clock.instant());
    return store.grantedTo(personId, departments);
  }

  @Override
  public boolean covers(Actor actor, Set<ContentLabel> labels) {
    return labels != null && !labels.isEmpty() && effective(actor).containsAll(labels);
  }

  public ContentLabelGrant assignment(Actor actor, SubjectType type, String subjectId) {
    requireSubject(actor, type, subjectId);
    return store.find(type, subjectId);
  }

  public ContentLabelGrant replace(Actor actor, ContentLabelGrant request) {
    requireSubject(actor, request.subjectType(), request.subjectId());
    return store.replace(request);
  }

  private void requireSubject(Actor actor, SubjectType type, String subjectId) {
    access.require(actor, "permissions.manage", null, null);
    if (type == null || subjectId == null || subjectId.isBlank())
      throw new IllegalArgumentException("请指定授权主体类型和编号");
    boolean exists = switch (type) {
      case DEPARTMENT -> directory.findOrganization(subjectId).isPresent();
      case PERSON -> directory.findPerson(subjectId).isPresent();
    };
    if (!exists) throw new IllegalArgumentException("授权主体不存在");
  }
}
