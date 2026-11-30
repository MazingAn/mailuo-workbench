package mailuo.workbench.bootstrap.wiring;

import java.math.BigDecimal;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.TreeMap;
import mailuo.workbench.ai.conversation.api.ResourceContext.*;
import mailuo.workbench.ai.conversation.application.AgentConversations;
import mailuo.workbench.ai.conversation.port.out.ResourceProvider;
import mailuo.workbench.business.contracts.application.ContractAmountRegister;
import mailuo.workbench.business.projects.api.ProjectReferences;
import mailuo.workbench.business.projects.application.ExecuteProjects;
import mailuo.workbench.platform.identity.api.AccessDenied;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.SharedBusinessReader;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
final class LatestProjectAmountSource implements ResourceProvider {
  private final ExecuteProjects projects;
  private final ContractAmountRegister prices;
  private final SharedBusinessReader employees;
  private final DateTimeFormatter timestamp;

  LatestProjectAmountSource(ExecuteProjects projects, ContractAmountRegister prices, SharedBusinessReader employees,
      @Value("${mailuo.projects.zone:Asia/Shanghai}") String zone) {
    this.projects = projects;
    this.prices = prices;
    this.employees = employees;
    this.timestamp = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss VV").withZone(ZoneId.of(zone));
  }
  @Override public String kind() { return "PROJECT_ACTIVITY_AMOUNT"; }
  @Override public List<Label> search(Actor actor, String query, int limit) { return List.of(); }
  @Override public Summary resolve(Actor actor, String id) {
    if (!"latest".equals(id)) throw new AgentConversations.Missing();
    if (!employees.activeEmployee(actor)) throw new AccessDenied();
    ExecuteProjects.LatestActivity activity;
    try { activity = projects.latestActivity(actor); }
    catch (ProjectReferences.Missing hidden) { throw new AgentConversations.Missing(); }
    var text = new StringBuilder();
    var identities = new ArrayList<String>();
    if (!activity.hasVisibleProjects()) text.append("当前可见项目台账暂无项目，无法核对项目进度和对应的合同额。");
    else if (activity.projects().isEmpty() && activity.undated() > 0)
      text.append("可见项目已有执行实绩，但旧记录没有可核实的实绩更新时间，暂时无法确定最近开展的是哪个项目及其合同额。");
    else if (activity.projects().isEmpty()) text.append("当前可见项目已有档案，但尚无可作为近期开展依据的执行实绩记录。仅建档、计划排期和历史补录不参与排序，暂时无法确定最近实际开展的项目及其合同额。");
    else {
      text.append("按可见项目最后一次实质更新执行状态、完成日期、执行说明或凭据的时间排序。建档、调整排期和历史补录不参与。");
      identities.add(activity.savedAt().toString());
      if (activity.undated() > 0) text.append("另有 ").append(activity.undated()).append(" 个可见项目有执行实绩，但旧记录缺少实绩更新时间，无法与以下项目比较先后。");
      text.append("可核实的最近实绩更新于 ").append(timestamp.format(activity.savedAt())).append("。");
      if (activity.tied() > 1) text.append("有 ").append(activity.tied()).append(" 个项目并列。");
      for (var project : activity.projects()) {
        identities.add(project.id());
        var state = switch (project.state()) {
          case IN_PROGRESS -> "进行中"; case BLOCKED -> "受阻"; case DONE -> "已完成";
          case SKIPPED -> "已跳过并记录执行凭据"; case TODO -> "待办并记录执行凭据";
        };
        text.append("\n\n「").append(project.name()).append("」的阶段「").append(project.stage()).append("」").append(state).append("。");
        if (project.inferredFirstSave()) text.append("该旧计划在首次保存时已有执行实绩，按首次保存时间核对。");
        appendContracts(actor, project, text, identities);
      }
      if (activity.projects().size() < activity.tied()) text.append("\n仅列出前 ").append(activity.projects().size()).append(" 个并列项目。");
    }
    return new Summary(new Label(new Ref(kind(), id), "最近执行的项目及合同额", "项目执行记录 · 已确认合同关联",
        List.of("项目执行","合同金额"), AmountEvidenceVersion.of(identities)), text.toString());
  }

  private void appendContracts(Actor actor, ExecuteProjects.ActiveProject project, StringBuilder text, List<String> identities) {
    var ids = new HashSet<String>();
    var sums = new TreeMap<String, BigDecimal>();
    int visible = 0, comparable = 0;
    for (var link : project.confirmedLinks()) {
      if (!ids.add(link.contractId())) continue;
      var readable = prices.linked(actor, link.contractId());
      if (readable.isEmpty()) continue;
      var contract = readable.get();
      var price = contract.price();
      visible++;
      identities.add(link.contractId());
      identities.add(Long.toString(link.revision()));
      if (price != null) identities.add(Long.toString(price.revision()));
      boolean usable = price != null && price.amount() != null && price.currency() != null;
      if (usable && price.revision() == link.revision()) {
        sums.merge(price.currency(), price.amount(), BigDecimal::add);
        comparable++;
      }
      if (visible > 5) continue;
      text.append("\n- 《").append(contract.title()).append("》（").append(contract.number()).append("），关联确认版本 v").append(link.revision()).append("。");
      if (price == null) { text.append("当前账号无法核对合同金额。"); continue; }
      text.append(price.draft() ? "当前可见草稿" : "已发布材料").append(" v").append(price.revision());
      if (usable) text.append(" 金额为 ").append(ContractRegisterAnswerSource.price(price.amount().toPlainString(), price.currency())).append("。");
      else text.append(" 的金额或币种尚待核实。");
      if (price.revision() != link.revision()) text.append("版本已变，无法用当前金额确认原关联版本的价款。");
    }
    if (visible == 0) text.append("当前可见范围内没有已确认关联的合同，无法核实合同额。");
    if (visible > 5) text.append("\n已确认可见合同共 ").append(visible).append(" 份，此处列出前 5 份。");
    if (visible > 1 && comparable > 0) {
      text.append("\n关联确认版本与当前可读版本一致的 ").append(comparable).append(" 份合同，按票面金额分币种小计");
      text.append(String.join("、", sums.entrySet().stream()
          .map(e -> ContractRegisterAnswerSource.price(e.getValue().toPlainString(), e.getKey())).toList())).append("。");
      text.append("项目实际分摊金额需另行核对。");
    }
  }
}
