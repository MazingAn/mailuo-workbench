package mailuo.workbench.business.contracts.api;

import java.util.List;
import java.util.Set;
import mailuo.workbench.platform.identity.api.ContentLabel;
import mailuo.workbench.platform.identity.api.PermissionModule;
import mailuo.workbench.platform.identity.api.PermissionModule.Permission;

public final class ContractPermissions {
  private ContractPermissions() {}

  public static final String MANAGE = "contracts.manage";
  public static final String DELETE = "contracts.delete";
  public static final String ORIGINAL = "contracts.original.read";
  public static final String FINANCE = "contracts.finance.read";
  public static final String TECHNICAL = "contracts.technical.read";

  public static PermissionModule module() {
    return new PermissionModule("contracts", "合同管理", List.of(
        new Permission(MANAGE, "维护合同"), new Permission(DELETE, "删除合同"), new Permission(ORIGINAL, "查看合同原件"),
        new Permission(FINANCE, "查看合同商务与财务信息"), new Permission(TECHNICAL, "查看合同技术信息")));
  }

  public record Part(String id, String name, List<String> fields, Set<ContentLabel> labels) {}
  public static final Part SUMMARY = new Part("summary", "合同标识",
      List.of("合同编号", "标题", "客户编号", "签署日期", "修订号"), Set.of());
  public static final Part BUSINESS_PART = new Part("business", "商务与财务",
      List.of("价款", "币种", "价款出处"), Set.of(ContentLabel.FINANCE));
  public static final Part TECHNICAL_PART = new Part("technical", "技术",
      List.of("技术摘录", "技术出处"), Set.of(ContentLabel.TECHNICAL));
  public static final Part WHOLE = new Part("whole", "完整原件与草稿",
      List.of("原件内容", "文件名", "草稿中的商务与技术资料"), Set.of(ContentLabel.FINANCE, ContentLabel.TECHNICAL));

  public enum Operation {
    VIEW, EDIT, DELETE, SUBMIT, OPEN_ORIGINAL, READ_FINANCE, READ_TECHNICAL
  }

  public record VerifiableOperation(Operation id, String name, String partId) {}
  public static final List<VerifiableOperation> OPERATIONS = List.of(
      new VerifiableOperation(Operation.VIEW, "查看合同摘要", SUMMARY.id()),
      new VerifiableOperation(Operation.EDIT, "编辑合同草稿", WHOLE.id()),
      new VerifiableOperation(Operation.DELETE, "删除合同", SUMMARY.id()),
      new VerifiableOperation(Operation.SUBMIT, "送审合同（含 SOP 调用）", WHOLE.id()),
      new VerifiableOperation(Operation.OPEN_ORIGINAL, "查看完整原件", WHOLE.id()),
      new VerifiableOperation(Operation.READ_FINANCE, "查看已发布商务与财务信息", BUSINESS_PART.id()),
      new VerifiableOperation(Operation.READ_TECHNICAL, "查看已发布技术信息", TECHNICAL_PART.id()));

  public static final List<Part> PARTS = List.of(SUMMARY, BUSINESS_PART, TECHNICAL_PART, WHOLE);
}
