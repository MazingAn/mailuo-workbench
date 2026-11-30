package mailuo.workbench.bootstrap.wiring;

import static mailuo.workbench.bootstrap.wiring.EmployeeListCapability.LIMIT;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import mailuo.workbench.ai.conversation.port.out.ResourceProvider;
import mailuo.workbench.bootstrap.ops.StandingSops;
import mailuo.workbench.bootstrap.wiring.EmployeeListCapability.Page;
import mailuo.workbench.bootstrap.wiring.EmployeeListCapability.Row;
import mailuo.workbench.business.crm.api.MarketCustomerAccess;
import mailuo.workbench.business.invoices.application.Invoices;
import mailuo.workbench.business.invoices.port.out.InvoiceStore;
import mailuo.workbench.platform.approval.api.Approvals;
import mailuo.workbench.platform.task.application.WorkTasks;
import mailuo.workbench.platform.task.domain.WorkTask;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class EmployeeListCapabilitiesConfiguration {
  @Bean EmployeeListCapability myOpenTasks(WorkTasks tasks) {
    return new EmployeeListCapability("task.my_open", "待办", "列出当前员工本人收件箱中进行中的待办事项和登记的截止时间。"
        + "截止日升序，无截止日排在最后。仅查询，不包含其他人、已完成或归档事项。",
        "MY_OPEN_TASKS", "我的进行中待办", false, List.of("待办标题","已登记的待办截止时间"), (actor, term) -> {
          var active = tasks.forPerson(actor, actor.employeeId()).active();
          var order = Comparator.comparing(WorkTask::dueAt, Comparator.nullsLast(Comparator.naturalOrder())).thenComparing(WorkTask::id);
          var rows = active.stream().sorted(order).limit(LIMIT)
              .map(task -> new Row(task.id(), task.title() + (task.dueAt() == null ? "" : "，截止 " + task.dueAt()))).toList();
          return new Page(rows, active.size() > LIMIT);
        }, "我的待办");
  }

  @Bean EmployeeListCapability myApprovals(Approvals approvals) {
    return new EmployeeListCapability("approval.my_submissions", "审批", "列出当前员工本人提交的审批事项和当前决定状态。"
        + "待我审核的收件箱是另一项工作。", "MY_APPROVAL_SUBMISSIONS", "我提交的审批", false, List.of("审批事项标题","审批状态"), (actor, term) -> {
          var requests = approvals.bySubmitter(actor.employeeId(), 0, LIMIT + 1);
          var rows = requests.stream().limit(LIMIT).map(item -> {
            String status = switch (item.status()) { case PENDING -> "审批中"; case APPROVED -> "已通过"; case RETURNED -> "已退回"; };
            return new Row(item.id(), item.item().title() + "，" + status);
          }).toList();
          return new Page(rows, requests.size() > LIMIT);
        });
  }

  @Bean EmployeeListCapability myStandingWork(StandingSops sops) {
    return new EmployeeListCapability("workflow.my_standing", "岗位流程", "列出本人当前任职岗位绑定的常设 SOP 名称、版本与可办理状态。",
        "MY_STANDING_SOPS", "我的岗位常设流程", false, List.of("岗位名称","流程名称或编号","当前可办理状态"), (actor, term) -> {
          var entries = sops.forEmployee(actor);
          var rows = entries.stream().sorted(Comparator.comparing(StandingSops.Entry::positionId)
              .thenComparing(StandingSops.Entry::sopId).thenComparing(StandingSops.Entry::version, Comparator.nullsFirst(Comparator.naturalOrder())))
              .limit(LIMIT).map(item -> new Row(item.positionId() + "/" + item.sopId() + "/" + item.version(),
                  item.positionName() + " · " + Objects.requireNonNullElse(item.sopName(), item.sopId())
                      + (item.version() == null ? "" : " v" + item.version()) + (item.canRun() ? "，可进入办理" : "，当前无办理入口"))).toList();
          return new Page(rows, entries.size() > LIMIT);
        });
  }

  @Bean EmployeeListCapability invoiceSearch(Invoices invoices) {
    return new EmployeeListCapability("invoice.search", "发票", "列出当前可见发票或以发票号码、购销方、备注中的原词搜索。"
        + "返回票号、开票日、价税合计及登记状态，按最近更新排列。仅支持关键词，不作金额统计或其他过滤。",
        "INVOICE_SEARCH", "当前可见发票", true, List.of("发票号码","开票日期","价税合计","发票登记状态"), (actor, term) -> {
          var page = invoices.list(actor, new InvoiceStore.Filter(term, null, null, null, null), 0, LIMIT);
          var rows = page.items().stream().map(entry -> {
            var data = entry.data();
            var status = switch (entry.status()) { case DRAFT -> "草稿"; case RECORDED -> "已登记"; case VOIDED -> "已作废"; };
            var amount = data.grossAmount() == null ? "价税合计未登记" : "价税合计 " + data.grossAmount() + " " + Objects.requireNonNullElse(data.currency(), "（币种未登记）");
            return new Row(entry.id(), Objects.requireNonNullElse(data.invoiceNumber(), "未登记票号") + "，"
                + Objects.requireNonNullElse(data.issuedOn(), "未登记开票日期") + "，" + amount + "，" + status);
          }).toList();
          return new Page(rows, page.hasMore());
        });
  }

  @Bean EmployeeListCapability projectDocumentSearch(@Qualifier("documentResourceProvider") ResourceProvider documents) {
    return new EmployeeListCapability("knowledge.search", "知识库", "在当前可见项目的知识资料中按标题、文件名、摘要或标签检索，列出匹配的资料名称及所属项目。"
        + "只列资料目录，不作全文搜索或解读，不限定某个项目。",
        "KNOWLEDGE_DOCUMENT_SEARCH", "当前可见项目知识资料", true, List.of("资料标题","所属项目名称","文件名"), (actor, term) -> {
          var hits = documents.search(actor, term, LIMIT + 1);
          var rows = hits.stream().limit(LIMIT)
              .map(label -> new Row(label.reference().id(), label.title() + "（" + label.detail() + "）")).toList();
          return new Page(rows, hits.size() > LIMIT);
        });
  }

  @Bean EmployeeListCapability assignedCustomers(MarketCustomerAccess customers) {
    return new EmployeeListCapability("market.my_customers", "市场客户", "列出分派给当前市场岗位员工负责或协办的客户，"
        + "可用客户检索词缩小名单。其他员工的客户不在此查询范围内。",
        "MY_MARKET_CUSTOMERS", "我负责或协办的客户", true, List.of("客户标准名称","员工与客户的关系","客户管理部门"), (actor, term) -> {
          var customersForEmployee = customers.assigned(actor,term,0,LIMIT + 1);
          var rows = customersForEmployee.stream().limit(LIMIT).map(customer -> {
            String role = switch (customer.role()) { case OWNER -> "负责"; case COLLABORATOR -> "协办"; case CONTRACT -> "合同关联"; };
            return new Row(customer.id(), customer.name() + "，" + role + "，" + customer.organizationName());
          }).toList();
          return new Page(rows, customersForEmployee.size() > LIMIT);
        });
  }

  @Bean EmployeeListCapability publishedSops(@Qualifier("sopResourceProvider") ResourceProvider definitions) {
    return new EmployeeListCapability("workflow.published", "岗位流程", "按流程名称或编号查询已发布的 SOP 目录及版本，也可以列出目录。"
        + "查询目录不代表当前岗位获准办理。",
        "PUBLISHED_SOP_SEARCH", "已发布的 SOP 流程", true, List.of("流程名称","流程编号","发布版本"), (actor, term) -> {
          var hits = definitions.search(actor,term,LIMIT + 1);
          var rows = hits.stream().limit(LIMIT).map(label -> new Row(label.reference().id(),
              label.title() + "（" + label.reference().id() + "）")).toList();
          return new Page(rows, hits.size() > LIMIT);
        });
  }
}
