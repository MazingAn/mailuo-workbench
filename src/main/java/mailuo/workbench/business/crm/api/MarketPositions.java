package mailuo.workbench.business.crm.api;

import java.util.Map;
import mailuo.workbench.platform.identity.api.Actor;

/** 可工作员工当前具备市场职责的任职，键为岗位编号，值为任职部门编号。 */
public interface MarketPositions {
  Map<String, String> currentPositions(Actor actor);
}
