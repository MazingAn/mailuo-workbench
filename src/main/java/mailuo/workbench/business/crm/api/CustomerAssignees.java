package mailuo.workbench.business.crm.api;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import mailuo.workbench.platform.directory.api.DirectoryQuery.AssignmentPerson;
import mailuo.workbench.platform.directory.api.DirectoryQuery.Person;

/** 客户关系维护用的候选与批量任职状态；调用方先检查指定客户的访问权限。 */
public interface CustomerAssignees {
  List<Person> candidates(String organizationId, String query);
  Map<String, AssignmentPerson> status(String organizationId, Collection<String> personIds);
}
