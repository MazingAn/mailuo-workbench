package mailuo.workbench.platform.identity.domain;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;
import mailuo.workbench.platform.identity.api.ContentLabel;

public record ContentLabelGrant(SubjectType subjectType, String subjectId, long version, Set<ContentLabel> labels) {
  public enum SubjectType { DEPARTMENT, PERSON }

  public ContentLabelGrant {
    if (subjectType == null || subjectId == null || subjectId.isBlank())
      throw new IllegalArgumentException("请指定授权主体类型和编号");
    if (version < 0 || version == Long.MAX_VALUE)
      throw new IllegalArgumentException("授权版本无效");
    if (labels == null || labels.stream().anyMatch(java.util.Objects::isNull))
      throw new IllegalArgumentException("请提交有效的内容标签，撤销授权请提交空数组");
    labels = labels.isEmpty() ? Set.of() : Collections.unmodifiableSet(EnumSet.copyOf(labels));
  }
}
