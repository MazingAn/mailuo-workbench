package mailuo.workbench.business.projects.port.out;

import java.util.List;
import mailuo.workbench.platform.identity.api.Actor;

/** 合同领域按调用人的当前权限返回可见摘要。 */
public interface ProjectContracts {
  record Contract(String id, String number, String title, String customerId, long revision) {}
  List<Contract> page(Actor actor, int offset, int limit);
  Contract requireReadable(Actor actor, String contractId);
}
