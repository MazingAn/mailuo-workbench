package mailuo.workbench.bootstrap.wiring;

import java.util.ArrayList;
import java.util.List;
import java.time.YearMonth;
import java.util.regex.Pattern;
import mailuo.workbench.ai.conversation.api.ResourceContext.*;
import mailuo.workbench.ai.conversation.application.AgentConversations;
import mailuo.workbench.ai.conversation.port.out.ResourceProvider;
import mailuo.workbench.business.contracts.application.ContractAmountRegister;
import mailuo.workbench.business.crm.api.CustomerDirectory;
import mailuo.workbench.platform.identity.api.AccessDenied;
import mailuo.workbench.platform.identity.api.Actor;
import org.springframework.stereotype.Component;

@Component
final class MaximumContractAmountSource implements ResourceProvider {
  private static final Pattern SOURCE_ID = Pattern.compile("maximum(?:/([1-9][0-9]{3})(?:-(0[1-9]|1[0-2]))?)?");
  private final ContractAmountRegister prices;
  private final CustomerDirectory customers;
  MaximumContractAmountSource(ContractAmountRegister prices, CustomerDirectory customers) {
    this.prices = prices;
    this.customers = customers;
  }
  @Override public String kind() { return "CONTRACT_AMOUNT_RANK"; }
  @Override public List<Label> search(Actor actor, String query, int limit) { return List.of(); }
  private record Selection(Summary summary, String contractId) {}
  @Override public Summary resolve(Actor actor, String id) { return select(actor,id).summary(); }
  @Override public java.util.Optional<String> selectedContract(Actor actor, String id, Ref receipt) {
    var selection = select(actor,id);
    return mailuo.workbench.ai.conversation.application.ResourceContexts.primaryEvidence(selection.summary()).equals(receipt)
        ? java.util.Optional.ofNullable(selection.contractId()) : java.util.Optional.empty();
  }
  private Selection select(Actor actor, String id) {
    var scope = SOURCE_ID.matcher(id == null ? "" : id);
    if (!scope.matches()) throw new AgentConversations.Missing();
    boolean scoped = scope.group(1) != null;
    ContractAmountRegister.Ranking rank;
    String period = "";
    if (scoped) {
      int year = Integer.parseInt(scope.group(1));
      boolean fullYear = scope.group(2) == null;
      int month = fullYear ? 1 : Integer.parseInt(scope.group(2));
      var start = YearMonth.of(year, month);
      var end = fullYear ? YearMonth.of(year, 12) : start;
      rank = prices.maximum(actor, start.atDay(1), end.atEndOfMonth());
      period = year + "年" + (fullYear ? "" : month + "月");
    } else rank = prices.maximum(actor);
    var text = new StringBuilder();
    var identities = new ArrayList<String>();
    if (scoped) {
      text.append("按合同登记的签订日期筛选 ").append(period).append("。");
      if (rank.restricted()) text.append("当前账号无法核对全部登记合同的金额，只能比较可核对的记录。");
      if (rank.registered() == 0) text.append("在签订日期和金额材料均可核对的合同中，该期间没有符合条件的登记。");
      else if (!rank.restricted()) text.append("该期间有 ").append(rank.registered()).append(" 份签订日期可核对的有效登记。");
      if (rank.undated()) text.append("另有可见合同缺少可核对的签订日期，无法判断是否属于该期间。");
    } else if (rank.registered() == 0) text.append("公司合同台账暂无正式登记合同。");
    else if (rank.restricted()) text.append("当前账号无法核对全部登记合同的金额，无法确定公司全台账的最大值。");
    else text.append("已核对公司合同台账全部 ").append(rank.registered()).append(" 份有效登记。");
    if (rank.registered() > 0) {
      if (rank.incomplete() > 0) text.append("有 ").append(rank.incomplete()).append(" 份可见合同的金额或币种缺失、无效，无法计入比较。");
      if (rank.drafts() > 0) text.append("本次按每份合同当前可见的材料版本比较，其中含未发布草稿，结果仅代表这些版本。");
      if (rank.groups().size() > 1) text.append("台账含多种币种，缺少统一折算汇率，无法确定跨币种的单一最大合同。");
      if (rank.groups().isEmpty()) text.append("目前没有可供比较的登记金额。");
      else if (!rank.restricted() && rank.incomplete() == 0 && rank.drafts() == 0 && rank.groups().size() == 1)
        text.append(scoped ? "按该期间可核对的已发布登记金额比较。" : "按公司全台账已发布的登记金额比较。");
    }
    for (var group : rank.groups()) {
      text.append("\n\n").append(group.currency()).append(" 可核对的最大金额为 ")
          .append(ContractRegisterAnswerSource.price(group.maximum().toPlainString(), group.currency()));
      if (group.tied() > 1) text.append("，共 ").append(group.tied()).append(" 份合同并列");
      text.append("。");
      for (var row : group.winners()) {
        identities.add(row.contractId());
        text.append("\n- 《").append(row.title()).append("》（").append(row.number()).append("），")
            .append(row.draft() ? "当前可见草稿" : "已发布材料").append(" v").append(row.revision());
        if (row.customerId() != null && !row.customerId().isBlank()) {
          try {
            var customer = customers.requireReadable(actor, row.customerId());
            identities.add(customer.id());
            text.append("，台账登记的签约客户为「").append(customer.name()).append("」。");
          } catch (CustomerDirectory.Missing | AccessDenied hidden) { text.append("，当前无法核实登记客户。"); }
        } else text.append("，缺少登记客户。");
      }
      if (group.tied() > group.winners().size()) text.append("\n仅列出前 ").append(group.winners().size()).append(" 份并列合同。");
    }
    String detail = scoped ? "合同台账 · " + period + "签订 · 按币种核对" : "合同台账 · 按币种核对";
    var summary = new Summary(new Label(new Ref(kind(), id), "合同金额及登记客户", detail,
        List.of("合同金额"), AmountEvidenceVersion.of(identities)), text.toString().strip());
    var single = rank.groups().size() == 1 && rank.groups().getFirst().tied() == 1
        ? rank.groups().getFirst().winners().getFirst().contractId() : null;
    return new Selection(summary,single);
  }
}
