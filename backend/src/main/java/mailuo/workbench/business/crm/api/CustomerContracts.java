package mailuo.workbench.business.crm.api;

import java.util.List;
import mailuo.workbench.platform.identity.api.Actor;

/** 客户访问由 CRM 核验；合同视图按当前账号的合同发布范围裁决。 */
public interface CustomerContracts {
  record ContractView(String id, String number, String title, String customerId, long revision, String status,
      boolean canEdit, boolean canReview, boolean canOpenOriginal, boolean canFinance, boolean canTechnical,
      String signedOn, String fulfillmentStatus, boolean canMaintainFulfillment, boolean canViewDraft, boolean canDelete) {}
  record Node(String id, String title, ContractView contract) {}

  /** includeRegisterTitles 仅供已有 CRM 主档读取权的调用方沿用登记标题。 */
  List<Node> forCustomer(Actor actor, String customerId, boolean includeRegisterTitles);
  default List<Node> forConversation(Actor actor, String customerId) { return List.of(); }
}
