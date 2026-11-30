package mailuo.workbench.platform.workflow.api;

import java.io.IOException;
import java.util.List;
import mailuo.workbench.platform.identity.api.Actor;

public interface Workflows {
  record UnitInfo(String id, int version, String name, String inputType, String outputType) {}

  List<UnitInfo> units();

  void validate(SopDefinition definition);

  void validate(ComponentDefinition definition);

  List<UnitInfo> plan(ComponentDefinition definition);
  List<UnitInfo> plan(SopDefinition definition);

  WorkUnit.Contract<?> inputOf(SopDefinition definition);

  Object execute(SopDefinition definition, Actor actor, Object input) throws IOException;

  Object resumeApproved(SopDefinition definition, int stepIndex, SopDefinition.Step gate, Object checkpoint);
}
