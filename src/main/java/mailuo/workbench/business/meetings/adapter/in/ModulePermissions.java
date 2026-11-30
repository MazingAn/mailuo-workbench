package mailuo.workbench.business.meetings.adapter.in;

import java.util.List;
import mailuo.workbench.platform.identity.api.PermissionModule;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@PermissionModule.Source
@Configuration(value = "meetingsPermissionModuleConfiguration", proxyBeanMethods = false)
public class ModulePermissions {
  @Bean PermissionModule meetingPermissions() {
    return new PermissionModule("meetings", "智能会议", List.of(new PermissionModule.Permission(
        "meetings.confirm", "代主持人确认会议", "办公室主任可在受邀会议中按主持人所属范围确认决议与任务")));
  }
}
