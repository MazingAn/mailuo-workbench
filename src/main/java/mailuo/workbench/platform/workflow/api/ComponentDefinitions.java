package mailuo.workbench.platform.workflow.api;

import java.util.List;
import java.util.Optional;

public interface ComponentDefinitions {
  List<ComponentDefinition> all();
  Optional<ComponentDefinition> find(String id, int version);
  void register(ComponentDefinition definition);
}
