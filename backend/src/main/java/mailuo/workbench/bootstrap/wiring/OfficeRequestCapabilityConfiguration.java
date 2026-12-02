package mailuo.workbench.bootstrap.wiring;

import java.util.List;
import java.util.Map;
import mailuo.workbench.ai.conversation.application.BusinessCapabilities;
import mailuo.workbench.ai.conversation.domain.ActionDraft;
import mailuo.workbench.platform.directory.api.DirectoryQuery;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class OfficeRequestCapabilityConfiguration {
  @Bean BusinessCapabilities.Module officeRequestCapability(DirectoryQuery directory) {
    var definition = new BusinessCapabilities.Definition("action.office_request", "办公审批",
        "员工明确要求发起本人的报销、请假或调休申请时，按该事项的员工原话准备可编辑的核对卡。询问制度、讨论条件、查询审批进度、替人签批和报销付款均不适用。",
        false, List.of(), List.of(), BusinessCapabilities.Mode.CONFIRM);
    return () -> List.of(new BusinessCapabilities.Registration(definition, request -> {
      if (directory.homeOrganizationOf(request.actor().employeeId()).isEmpty())
        return BusinessCapabilities.Result.issue(BusinessCapabilities.Status.NEEDS_INPUT, "请联系人事设置本人的归属部门，再发起办公申请。");
      String source = request.clause().strip();
      if (source.isEmpty() || source.length() > 2000)
        return BusinessCapabilities.Result.issue(BusinessCapabilities.Status.NEEDS_INPUT, "请用 1 至 2000 字说明本次办公申请。");
      return new BusinessCapabilities.Result("请核对申请内容，补齐所需材料后提交审批。", List.of(),
          new ActionDraft(ActionDraft.OFFICE_REQUEST, Map.of("source", source)));
    }));
  }
}
