package mailuo.workbench.business.filework.adapter.in;

import java.util.List;
import mailuo.workbench.platform.identity.api.PermissionModule;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 由能力所属模块发布真实可授予的动作，不代替用例内的资源授权。 */
@PermissionModule.Source
@Configuration(value = "filesPermissionModuleConfiguration", proxyBeanMethods = false)
public class ModulePermissions {
  @Bean PermissionModule filesPermissionModule() {
    return new PermissionModule("files", "文件提交", List.of(
        new PermissionModule.Permission("files.submit", "提交文件", "以本人身份提交，SOP 绑定不能替代资料授权。"),
        new PermissionModule.Permission("files.read", "查看文件", "文件及回执按当前资料范围检查。")));
  }
}
