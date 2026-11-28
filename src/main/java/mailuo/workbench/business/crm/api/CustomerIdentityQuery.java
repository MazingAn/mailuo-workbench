package mailuo.workbench.business.crm.api;

import java.util.List;
import java.util.Optional;
import mailuo.workbench.platform.identity.api.Actor;

/** 精确核对客户身份与归口关系，客户本人及单位都遵循当前读者的 CRM 范围。 */
public interface CustomerIdentityQuery extends CustomerDirectory {
  List<CustomerCard> exactIdentities(Actor actor, String term, int limit);
  Optional<CustomerCard> affiliatedCompany(Actor actor, String personId, boolean requireContact);
}
