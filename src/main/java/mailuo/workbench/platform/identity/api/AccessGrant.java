package mailuo.workbench.platform.identity.api;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

public record AccessGrant(
    UUID id,
    String personId,
    String roleId,
    Scope scope,
    Set<String> organizationIds,
    String createdBy,
    Instant effectiveUntil) {
  public enum Scope {
    ALL,
    SELF,
    DEPARTMENT,
    DESCENDANTS
  }

  public AccessGrant {
    if (id == null
        || personId == null
        || personId.isBlank()
        || roleId == null
        || roleId.isBlank()
        || scope == null
        || createdBy == null
        || createdBy.isBlank()) throw new IllegalArgumentException("请完整填写授权");
    organizationIds = organizationIds == null ? Set.of() : Set.copyOf(organizationIds);
    if ((scope == Scope.DEPARTMENT || scope == Scope.DESCENDANTS) && organizationIds.isEmpty())
      throw new IllegalArgumentException("部门授权须指定范围");
    if ((scope == Scope.ALL || scope == Scope.SELF) && !organizationIds.isEmpty())
      throw new IllegalArgumentException("全公司和本人范围不填写部门");
  }
}
