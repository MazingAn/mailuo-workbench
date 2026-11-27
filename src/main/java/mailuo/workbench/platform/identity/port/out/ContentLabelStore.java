package mailuo.workbench.platform.identity.port.out;

import java.util.Set;
import mailuo.workbench.platform.identity.api.ContentLabel;
import mailuo.workbench.platform.identity.domain.ContentLabelGrant;
import mailuo.workbench.platform.identity.domain.ContentLabelGrant.SubjectType;

public interface ContentLabelStore {
  ContentLabelGrant find(SubjectType type, String subjectId);

  /** 以请求的版本为前提，替换授权并返回新版本。 */
  ContentLabelGrant replace(ContentLabelGrant request);

  Set<ContentLabel> grantedTo(String personId, Set<String> departmentIds);
}
