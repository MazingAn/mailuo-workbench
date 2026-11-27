package mailuo.workbench.platform.workflow.api;

import java.util.List;
import java.util.Optional;

/** 企业共享的不可变 SOP 版本。不同版本可以并存，运行方明确选用其中一版。 */
public interface SopDefinitions {
  List<SopDefinition> all();
  Optional<SopDefinition> find(String id, int version);
  void register(SopDefinition definition);
}
