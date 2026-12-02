package mailuo.workbench.bootstrap.wiring;

import static mailuo.workbench.bootstrap.wiring.EmployeeListCapability.LIMIT;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import mailuo.workbench.ai.conversation.port.out.ResourceProvider;
import mailuo.workbench.bootstrap.ops.StandingSops;
import mailuo.workbench.bootstrap.ops.ApprovalInbox;
import mailuo.workbench.ai.modelgateway.application.ModelGateway;
import mailuo.workbench.business.meetings.application.SmartMeetings;
import mailuo.workbench.business.projects.application.MyProjects;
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
  @Bean EmployeeListCapability employeeMeetings(SmartMeetings meetings) {
    return new EmployeeListCapability("meeting.my_meetings", "会议", "列出我主持或参加的会议、会议时间和派给我的任务数。",
        "MY_MEETINGS", "我的会议", false, List.of("会议主题","开始时间","确认派给本人的任务数"), (actor, term) -> {
          var page = meetings.listMine(actor, 0, LIMIT + 1);
          var rows = page.stream().limit(LIMIT).map(m -> {
            var time = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
                .withZone(java.time.ZoneId.of("Asia/Shanghai")).format(m.startAt());
            var assigned = m.tasks().stream().filter(t -> actor.employeeId().equals(t.ownerId())).count();
            return new Row(m.id(), m.topic() + "，北京时间 " + time + "，"
                + (m.hostId().equals(actor.employeeId()) ? "我主持" : "我参会") + "，已派给我 " + assigned + " 项待办");
          }).toList();
          return new Page(rows, page.size() > LIMIT);
        }, "我的会议");
  }

  @Bean EmployeeListCapability employeeProjects(MyProjects projects) {
    return new EmployeeListCapability("project.my_participation", "项目", "列出本人实际负责项目、阶段或任务的项目，以及当前阶段和进度。",
        "MY_PARTICIPATING_PROJECTS", "我参与的项目", false, List.of("参与项目","我的角色","我负责的环节","当前阶段","已完成阶段占比"), (actor, term) -> {
          var page = projects.list(actor, null, LIMIT);
          return new Page(page.items().stream().map(item -> {
            var roles = item.roles().stream().map(role -> switch (role) {
              case PROJECT_OWNER -> "项目负责人"; case STAGE_OWNER -> "阶段负责人"; case TASK_OWNER -> "任务负责人";
            }).collect(java.util.stream.Collectors.joining("、"));
            String stages = item.myStages().stream().map(stage -> stage.title()).collect(java.util.stream.Collectors.joining("、"));
            return new Row(item.id(), item.name() + "，" + roles
                + (stages.isEmpty() ? "" : "，我负责的环节 " + stages)
                + (item.currentStage() == null ? "" : "，当前阶段 " + item.currentStage())
                + (item.stagePercent() == null ? "，尚无阶段完成比例" : "，已完成阶段占比 " + item.stagePercent() + "%"));
          }).toList(), page.nextAfter() != null);
        }, "我的项目");
  }

  @Bean EmployeeListCapability employeeApprovalInbox(ApprovalInbox inbox) {
    return new EmployeeListCapability("approval.my_inbox", "审批", "列出当前员工有权审核、等待本人或本部门审核人处理的普通审批单。",
        "MY_APPROVAL_INBOX", "待我审批", false, List.of("待审标题","提交时间"), (actor, term) -> {
          var page = inbox.pending(actor, 0, LIMIT + 1);
          return new Page(page.stream().limit(LIMIT).map(r -> new Row(r.id(), r.item().title() + "，提交于 " + r.createdAt())).toList(),
              page.size() > LIMIT);
        }, "待我审批");
  }

  @Bean EmployeeListCapability employeeWeek(mailuo.workbench.business.workrecords.application.PersonalWorkRecords records,
      java.time.Clock clock) {
    return new EmployeeListCapability("worklog.my_week", "工时与周报", "概览本人本周登记的总工时、成长记录数量和个人周报保存状态。",
        "MY_WORK_WEEK", "我的本周工作记录", false, List.of("本周已登记总分钟数","本周成长条数","个人周报保存状态"), (actor, term) -> {
          var week = records.week(actor, java.time.LocalDate.now(clock.withZone(java.time.ZoneId.of("Asia/Shanghai"))));
          var minutes = week.hours().stream().mapToLong(e -> e.minutes()).sum();
          return new Page(List.of(new Row(week.start().toString(), week.start() + " 至 " + week.end()
              + "，已登记工时 " + minutes + " 分钟，成长记录 " + week.growth().size() + " 条，个人周报"
              + (week.report() == null ? "尚未保存" : "已保存"))), false);
        }, "我的本周工时");
  }

  @Bean EmployeeListCapability employeeQuota(ModelGateway models) {
    return new EmployeeListCapability("model.my_quota", "个人额度", "查询本人按北京时间当日的模型额度、已计及占用 token。会议额度单列。",
        "MY_MODEL_QUOTA", "我的今日模型额度", false, List.of("每日上限","已计 token","占用 token","剩余额度"), (actor, term) -> {
          if (actor.superAdmin()) return new Page(List.of(new Row("admin", "管理员账号不受个人每日额度限制。")), false);
          var quotas = models.personalQuotas(actor);
          return new Page(quotas.stream().limit(LIMIT).map(q -> new Row(q.routeId(), q.name() + "，上限 " + q.limit()
              + "，已计 " + q.charged() + "，占用 " + q.held() + "，剩余 " + q.remaining() + " token")).toList(), quotas.size() > LIMIT);
        }, "我的模型额度");
  }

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
