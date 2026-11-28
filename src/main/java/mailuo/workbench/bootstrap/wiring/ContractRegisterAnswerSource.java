package mailuo.workbench.bootstrap.wiring;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import mailuo.workbench.ai.conversation.api.ResourceContext.Label;
import mailuo.workbench.ai.conversation.api.ResourceContext.Ref;
import mailuo.workbench.ai.conversation.api.ResourceContext.Summary;
import mailuo.workbench.ai.conversation.application.AgentConversations;
import mailuo.workbench.ai.conversation.application.ContractRegisterQuestion;
import mailuo.workbench.ai.conversation.application.ContractCustomer;
import mailuo.workbench.business.contracts.application.CustomerSignedContracts;
import mailuo.workbench.business.crm.api.CustomerDirectory;
import mailuo.workbench.business.projects.api.ProjectExecution.ContractProgressFact;
import mailuo.workbench.business.projects.api.ProjectExecution.StepState;
import mailuo.workbench.business.projects.api.ProjectReferences;
import mailuo.workbench.business.projects.application.ExecuteProjects;
import mailuo.workbench.platform.identity.api.AccessDenied;
import mailuo.workbench.ai.conversation.port.out.ResourceProvider;
import mailuo.workbench.business.contracts.application.LatestSignedContracts;
import mailuo.workbench.platform.identity.api.Actor;
import org.springframework.stereotype.Component;

@Component
final class ContractRegisterAnswerSource implements ContractRegisterQuestion.Answers, ContractCustomer.Directory, ResourceProvider {
  private final LatestSignedContracts contracts;
  private final CustomerSignedContracts customers;
  private final ExecuteProjects projects;

  ContractRegisterAnswerSource(LatestSignedContracts contracts, CustomerSignedContracts customers, ExecuteProjects projects) {
    this.contracts = contracts;
    this.customers = customers;
    this.projects = projects;
  }

  private ContractCustomer.Identity identity(CustomerSignedContracts.Customer customer) {
    return new ContractCustomer.Identity(customer.id(), customer.name(), customer.number());
  }
  @Override public List<ContractCustomer.Identity> exact(Actor actor, String term) {
    return customers.matches(actor, term).stream().map(this::identity).toList();
  }
  @Override public ContractCustomer.Identity visible(Actor actor, String id) {
    try { return identity(customers.identity(actor, id)); }
    catch (CustomerDirectory.Missing missing) { throw new AgentConversations.Missing(); }
  }

  @Override public String kind() { return ContractRegisterQuestion.SOURCE; }
  @Override public List<Label> search(Actor actor, String query, int limit) { return List.of(); }

  private record Selection(Summary summary, String contractId) {}
  @Override public Summary answer(Actor actor, ContractRegisterQuestion query) { return select(actor, query).summary(); }

  private Selection select(Actor actor, ContractRegisterQuestion query) {
    CustomerSignedContracts.ScopeResult scope = null;
    LatestSignedContracts.Result result;
    if (query.customer() == null) result = contracts.read(actor, query.price(), query.fromInclusive(), query.throughInclusive());
    else {
      var customer = query.customer();
      if (customer.tentative() && !customers.matches(actor, customer.spelling()).isEmpty()) throw new AgentConversations.Missing();
      try {
        scope = customers.read(actor, customer.id(), CustomerSignedContracts.Relation.valueOf(customer.role().name()),
            query.price(), query.fromInclusive(), query.throughInclusive());
      } catch (CustomerDirectory.Missing missing) { throw new AgentConversations.Missing(); }
      result = scope.result();
    }
    var related = new StringBuilder();
    var text = new StringBuilder();
    var selection = new StringBuilder(query.period().isEmpty() ? "" : query.period() + "/").append(result.tieCount()).append('/').append(result.undated());
    if (scope != null) {
      var person = scope.subject().name();
      selection.append('|').append(scope.subject().id()).append('|').append(scope.relation()).append('|')
          .append(scope.target() == null ? "" : scope.target().id());
      if (query.customer().tentative())
        text.append("未找到与「").append(query.customer().spelling()).append("」完全匹配的可见客户。如果你指的是近音候选「").append(person).append("」，其登记情况如下。\n\n");
      if (scope.target() == null) text.append("当前无法核实「").append(person).append("」与指定单位的关系。");
      else if (scope.relation() == CustomerSignedContracts.Relation.DIRECT) text.append("按客户「").append(person).append("」名下的合同登记查询。");
      else {
        if (query.customer().role() == ContractCustomer.Role.REGISTERED_OR_AFFILIATED)
          text.append("「").append(person).append("」个人名下没有合同登记。");
        text.append("CRM 登记的").append(scope.relation() == CustomerSignedContracts.Relation.COMPANY_CONTACT ? "联系人所在单位" : "归口单位")
            .append("是「").append(scope.target().name()).append("」，以下查询该单位名下的合同。台账未据此确认「")
            .append(person).append("」本人签署。");
      }
      text.append("\n\n");
    }
    if (result.rows().isEmpty()) {
      if (scope != null && scope.target() == null) text.append("没有可核对的合同。");
      else if (scope != null && query.period().isEmpty() && result.undated() == 0) text.append("该客户名下暂无正式登记合同。");
      else if (query.period().isEmpty())
        text.append(result.undated() == 0 ? "合同台账中还没有已登记的合同。" : "台账里的合同都缺少当前可核对的签订日期，暂时无法确定哪一份最近签订。");
      else {
        text.append("在有可核对签订日期的合同中，").append(query.periodLabel()).append("没有符合条件的登记。");
        if (result.undated() > 0) text.append("另有 ").append(result.undated()).append(" 份缺少可核对日期，无法判断是否属于这个期间。");
      }
    } else {
      if (!query.period().isEmpty()) text.append("限定 ").append(query.periodLabel()).append("，");
      if (result.tieCount() == 1) text.append("按可核对的签订日期，最近一份是");
      else text.append("最近的签订日期有 ").append(result.tieCount()).append(" 份合同并列。");
      for (var row : result.rows()) {
        if (result.tieCount() > 1) text.append("\n\n");
        selection.append('\n').append(row.id()).append('/').append(row.signedOn());
        text.append("《").append(row.title()).append("》（").append(row.number()).append("），签订于 ").append(row.signedOn()).append("。");
        if (query.price()) {
          if (!row.priceVisible()) text.append("当前账号无权查看该合同的登记金额。");
          else if (row.amount() == null || row.amount().isBlank() || row.currency() == null || row.currency().isBlank())
            text.append("当前可见的合同材料尚未完整登记金额和币种。");
          else text.append(row.draftPrice() ? "当前合同材料草稿列明的金额为 " : "已发布合同材料列明的金额为 ")
              .append(price(row.amount(), row.currency())).append("。");
        }
        if (query.projects()) appendProjects(actor, row.id(), text, related);
      }
      if (result.rows().size() < result.tieCount()) text.append("\n仅列出前 ").append(result.rows().size()).append(" 份。");
      if (result.undated() > 0) text.append("\n另有 ").append(result.undated()).append(" 份登记缺少可核对的签订日期，未参与排序。");
      if (query.profit()) text.append("\n\n合同台账没有已核算的利润数据。核实这笔业务的盈利还需要对应的收入和成本。");
    }
    var body = text.toString();
    var id = query.key() + "#" + digest(selection.toString()) + "#" + digest(body + related);
    var summary = new Summary(new Label(new Ref(kind(), id), query.projects() ? "合同关联项目与进度" : "最近签订的合同", query.projects() ? "合同台账 · 项目执行记录" : "合同台账 · 签订日期", List.of("台账"), 1), body);
    return new Selection(summary, result.tieCount() == 1 && result.rows().size() == 1 ? result.rows().getFirst().id() : null);
  }

  @Override public java.util.Optional<String> singleContract(Actor actor, String evidenceId) {
    return java.util.Optional.ofNullable(verified(actor, evidenceId).contractId());
  }
  @Override public java.util.Optional<String> selectedContract(Actor actor, String id, Ref receipt) {
    return new Ref(kind(),id).equals(receipt) ? singleContract(actor,id) : java.util.Optional.empty();
  }

  @Override public Summary resolve(Actor actor, String id) { return verified(actor, id).summary(); }
  private Selection verified(Actor actor, String id) {
    if (id == null || id.length() > 650 || !id.matches("[a-zA-Z0-9_+~/\\-]+#[0-9a-f]{64}#[0-9a-f]{64}")) throw new AgentConversations.Missing();
    var query = ContractRegisterQuestion.fromKey(id.substring(0, id.indexOf('#')));
    if (query == null) throw new AgentConversations.Missing();
    var current = select(actor, query);
    if (!id.equals(current.summary().label().reference().id())) throw new AgentConversations.Missing();
    return current;
  }

  private void appendProjects(Actor actor, String contract, StringBuilder text, StringBuilder evidence) {
    List<ContractProgressFact> linked;
    try { linked = projects.confirmedProgressForConversation(actor, contract); }
    catch (ProjectReferences.Missing | AccessDenied hidden) {
      text.append("\n当前账号无法核验这份合同的项目关联。");
      return;
    }
    appendProjects(linked, contract, text, evidence);
  }

  static void appendProjects(List<ContractProgressFact> linked, String contract, StringBuilder text, StringBuilder evidence) {
    if (linked.isEmpty()) {
      text.append("\n\n这份合同在你可见的项目中尚无已确认关联，因此暂无对应的项目进度可报。");
      return;
    }
    text.append("\n\n已确认关联 ").append(linked.size()).append(" 个可见项目。");
    for (var item : linked.stream().sorted(java.util.Comparator.comparing(ContractProgressFact::projectId)).limit(8).toList()) {
      evidence.append('|').append(contract).append('/').append(item.projectId());
      text.append("\n- ").append(describeProgress(item));
    }
    if (linked.size() > 8) text.append("\n仅列出前 8 个项目。");
  }

  static String describeProgress(ContractProgressFact item) {
    var text = new StringBuilder("「").append(item.name()).append("」");
    for (var field : item.reportedPercents())
      text.append("，档案登记的").append(field.fieldLabel()).append("为 ").append(field.percent())
          .append(field.percent().endsWith("%") ? "" : "%");
    if (item.stagePercent() == null) {
      text.append("，尚无已保存的阶段计划。");
      return text.toString();
    }
    var status = switch (item.executionState()) {
      case "COMPLETED" -> "已完成"; case "BLOCKED" -> "有阻塞"; case "IN_PROGRESS" -> "进行中"; default -> "尚未开始";
    };
    text.append("，执行计划").append(status).append("。已完成或跳过的阶段占 ").append(item.stagePercent()).append("%。");
    item.stages().stream().filter(s -> s.state() != StepState.DONE && s.state() != StepState.SKIPPED).findFirst()
        .ifPresent(s -> text.append("当前待跟进阶段：").append(s.title()).append("。"));
    return text.toString();
  }

  static String price(String amount, String currency) {
    String value = amount;
    try {
      var number = new java.math.BigDecimal(amount);
      var format = java.text.NumberFormat.getNumberInstance(java.util.Locale.ROOT);
      format.setMaximumFractionDigits(Math.max(0, number.scale()));
      value = format.format(number);
    } catch (NumberFormatException legacyText) { /* Preserve the registered value. */ }
    return "CNY".equalsIgnoreCase(currency) ? "人民币 " + value + " 元" : value + " " + currency;
  }

  static String digest(String text) {
    try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8))); }
    catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
  }
}
