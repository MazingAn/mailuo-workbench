package mailuo.workbench.platform.workflow.api;

import java.util.List;

public record ComponentDefinition(String id, int version, String name, String inputType, String outputType,
                                  List<SopDefinition.Step> steps, String capabilityId) {
  public ComponentDefinition(String id, int version, String name, String inputType, String outputType,
      List<SopDefinition.Step> steps) { this(id, version, name, inputType, outputType, steps, null); }

  public ComponentDefinition {
    steps = SopDefinition.validate(id, version, name, steps);
    if (capabilityId != null && (capabilityId.isBlank() || capabilityId.length() > 128))
      throw new IllegalArgumentException("能力标识须有内容且最多 128 字符");
    if (inputType == null || inputType.isBlank() || inputType.length() > 128
        || outputType == null || outputType.isBlank() || outputType.length() > 128)
      throw new IllegalArgumentException("组件需要声明输入契约和输出契约");
  }
}
