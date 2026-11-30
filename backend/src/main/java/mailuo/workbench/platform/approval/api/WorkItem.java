package mailuo.workbench.platform.approval.api;

import java.util.HashSet;
import java.util.List;
import mailuo.workbench.platform.workflow.api.WorkUnit;

public record WorkItem(String requestKey, String title, String goal, String annotation,
                       List<ResourceRef> attachments, String nextAgent, String prompt) {
  public static final WorkUnit.Contract<WorkItem> INPUT = new WorkUnit.Contract<>("work-item.v1", WorkItem.class);

  public record ResourceRef(String domain, String id, long version) {
    public ResourceRef {
      require(domain, "引用领域", 100);
      require(id, "资源标识", 256);
      if (version < 1) throw new IllegalArgumentException("资料引用需要正整数版本");
    }
  }

  public WorkItem {
    require(requestKey, "请求键", 200);
    require(title, "标题", 256);
    require(goal, "目标", 4000);
    annotation = optional(annotation, "批注", 8000);
    nextAgent = optional(nextAgent, "下一处理主体", 200);
    prompt = optional(prompt, "交接指令", 16000);
    attachments = attachments == null ? List.of() : attachments;
    if (attachments.size() > 64 || attachments.stream().anyMatch(java.util.Objects::isNull)
        || new HashSet<>(attachments).size() != attachments.size())
      throw new IllegalArgumentException("每次最多引用 64 项资料，引用须完整且互不重复");
    attachments = List.copyOf(attachments);
  }

  private static void require(String value, String label, int maximum) {
    if (value == null || value.isBlank() || value.length() > maximum)
      throw new IllegalArgumentException(label + "须有内容且最多 " + maximum + " 字符");
  }

  private static String optional(String value, String label, int maximum) {
    if (value != null && value.length() > maximum) throw new IllegalArgumentException(label + "最多 " + maximum + " 字符");
    return value == null ? "" : value;
  }
}
