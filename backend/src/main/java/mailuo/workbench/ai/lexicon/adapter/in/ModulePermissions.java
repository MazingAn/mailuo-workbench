package mailuo.workbench.ai.lexicon.adapter.in;

import java.util.List;
import mailuo.workbench.platform.identity.api.PermissionModule;
import org.springframework.context.annotation.*;

@PermissionModule.Source
@Configuration(value="speechVocabularyPermissions",proxyBeanMethods=false)
public class ModulePermissions {
  @Bean PermissionModule speechVocabularyModule() {
    return new PermissionModule("speech-vocabulary","语音词库",List.of(
        new PermissionModule.Permission("speech.lexicon.read","读取部门语音术语","不扩大员工和客户的业务读取范围。"),
        new PermissionModule.Permission("speech.lexicon.manage","维护企业语音术语","编辑草稿，不直接发布，不修改人员和客户主数据。"),
        new PermissionModule.Permission("speech.lexicon.publish","发布和停用企业语音术语")));
  }
}
