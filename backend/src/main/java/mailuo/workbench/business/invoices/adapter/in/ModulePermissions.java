package mailuo.workbench.business.invoices.adapter.in;
import java.util.List;
import mailuo.workbench.platform.identity.api.PermissionModule;
import org.springframework.context.annotation.*;
@PermissionModule.Source
@Configuration(value="invoicePermissionModuleConfiguration",proxyBeanMethods=false)
public class ModulePermissions {
  @Bean PermissionModule invoicePermissions(){return new PermissionModule("invoices","发票与财务资料",List.of(
      new PermissionModule.Permission("invoices.read","查看发票","按部门及本人范围读取发票资料、原件和当前可访问的关联来源"),
      new PermissionModule.Permission("invoices.manage","维护发票草稿","编辑资料、上传原件，不自动登记付款或项目完成"),
      new PermissionModule.Permission("invoices.confirm","确认及作废发票","核对登记或填写原因作废，保留原始资料和操作人")));}
  @Bean PermissionModule financePermissions(){return new PermissionModule("finance","财务资金",List.of(
      new PermissionModule.Permission("finance.reconcile","财务资金核销","在获授部门登记实际收付款及退款、逐笔核销并凭原因整笔冲正；需部门或公司范围")));}
}
