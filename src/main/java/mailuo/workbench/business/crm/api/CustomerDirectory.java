package mailuo.workbench.business.crm.api;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import mailuo.workbench.business.crm.api.CustomerCard;
import mailuo.workbench.platform.identity.api.Actor;

/** 关联业务使用稳定客户编号，读取时按当前员工的部门范围裁决。 */
public interface CustomerDirectory {
  CustomerCard requireReadable(Actor actor, String customerId);

  record CompanyMatch(String id, String name, java.util.List<String> aliases) {}
  default java.util.List<CompanyMatch> matchCompanies(Actor actor, String query, int limit) { return java.util.List.of(); }
  default Optional<CompanyMatch> suggestCompany(Actor actor, List<String> names, Set<String> organizations) {
    return Optional.empty();
  }

  final class Missing extends RuntimeException {}
}
