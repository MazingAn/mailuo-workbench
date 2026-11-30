package mailuo.workbench.platform.directory.port.out;

import java.util.List;
import java.util.Optional;

/** 工作台配置属于岗位，岗位删除时随之删除。 */
public interface PositionWorkbenchStore {
  record Configuration(String templateId, List<String> componentIds, long version) {
    public Configuration { componentIds = List.copyOf(componentIds); }
  }
  Optional<Configuration> workbench(String positionId);
  void saveWorkbench(String positionId, long expectedVersion, Configuration replacement);
}
