package mailuo.workbench.ai.conversation.domain;

import java.util.List;
import java.util.Map;
import java.util.Set;
import mailuo.workbench.ai.conversation.api.ResourceContext.Ref;

/** An uncommitted form. Receipts are read from the owning business service. */
public record ActionDraft(String kind, Map<String, String> fields) {
  public static final String CONTRACT_PROJECT = "CONTRACT_PROJECT";
  public static final String OFFICE_REQUEST = "OFFICE_REQUEST";
  public ActionDraft {
    var keys = switch (kind == null ? "" : kind) {
      case "CRM_INTERVIEW" -> Set.of("customerId", "customerName", "companyId", "companyName", "contactName", "contactNotes", "subject", "outcome", "taskTitle", "dueAt");
      case CONTRACT_PROJECT -> Set.of("contractId", "contractTitle");
      case OFFICE_REQUEST -> Set.of("source");
      case "PROJECT_NOTE" -> Set.of("projectId", "projectName", "stepId", "stageTitle", "version", "note");
      default -> throw new IllegalArgumentException("不支持的办理草稿");
    };
    var optional = kind.equals("CRM_INTERVIEW") ? Set.of("contactPhone", "contactEmail") : Set.<String>of();
    if (fields == null || !fields.keySet().containsAll(keys) || fields.keySet().stream().anyMatch(k -> !keys.contains(k) && !optional.contains(k)) || fields.entrySet().stream().anyMatch(e ->
        e.getValue() == null || e.getValue().length() > 3000 || !optional.contains(e.getKey()) && !e.getKey().equals("contactNotes") && e.getValue().isBlank()))
      throw new IllegalArgumentException("办理草稿字段不完整");
    fields = Map.copyOf(fields);
  }

  public void checkSources(List<Ref> refs) {
    if (kind.equals(OFFICE_REQUEST)) {
      if (!refs.isEmpty()) throw new IllegalArgumentException("本人办公申请只使用本次原话");
      return;
    }
    if (kind.equals(CONTRACT_PROJECT)) {
      if (!refs.contains(new Ref("CONTRACT", fields.get("contractId")))) throw new IllegalArgumentException("办理草稿缺少合同依据");
      return;
    }
    var required = kind.equals("PROJECT_NOTE") ? List.of(new Ref("PROJECT", fields.get("projectId")))
        : List.of(new Ref("CUSTOMER", fields.get("customerId")), new Ref("CUSTOMER", fields.get("companyId")));
    if (!refs.containsAll(required)) throw new IllegalArgumentException("办理草稿缺少对应的授权来源");
  }
}
