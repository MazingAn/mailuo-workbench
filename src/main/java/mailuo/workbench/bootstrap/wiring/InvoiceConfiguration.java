package mailuo.workbench.bootstrap.wiring;

import com.mongodb.client.MongoDatabase;
import java.time.Clock;
import java.util.*;
import mailuo.workbench.business.invoices.adapter.out.mongo.MongoInvoices;
import mailuo.workbench.business.invoices.adapter.out.mongo.MongoFinanceLedger;
import mailuo.workbench.business.invoices.application.CashReconciliation;
import mailuo.workbench.business.invoices.application.BankStatementImports;
import mailuo.workbench.business.invoices.api.InvoiceFile.Source;
import mailuo.workbench.business.invoices.application.Invoices;
import mailuo.workbench.business.invoices.port.out.*;
import mailuo.workbench.business.crm.application.CrmCustomers;
import mailuo.workbench.business.crm.api.CustomerDirectory;
import mailuo.workbench.business.contracts.application.ContractManagement;
import mailuo.workbench.business.projects.application.Projects;
import mailuo.workbench.business.projects.api.ProjectReferences;
import mailuo.workbench.platform.directory.api.DirectoryRoster;
import mailuo.workbench.platform.evidence.api.OriginalFiles;
import mailuo.workbench.platform.identity.api.*;
import org.springframework.context.annotation.*;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods=false)
public class InvoiceConfiguration {
  @Bean BankStatementImports bankStatementImports(StatementStore statements,FinanceStore finance,CashReconciliation cash,Clock clock) {
    return new BankStatementImports(statements,finance,cash,clock);
  }
  @Bean MongoFinanceLedger financeLedger(MongoDatabase database,JsonMapper json){return new MongoFinanceLedger(database,json);}
  @Bean CashReconciliation cashReconciliation(FinanceStore finance,InvoiceStore invoices,InvoiceSources sources,ResourceAccess access,Clock clock) {
    return new CashReconciliation(finance,invoices,sources,access,clock.withZone(java.time.ZoneId.of("Asia/Shanghai")));
  }
  @Bean MongoInvoices invoiceStore(MongoDatabase database,JsonMapper json){return new MongoInvoices(database,json);}
  @Bean InvoiceSources invoiceSources(DirectoryRoster directory,CrmCustomers customers,ContractManagement contracts,Projects projects){return new InvoiceSources(){
    public List<Department> departments(){return directory.allOrganizations().stream().map(org->new Department(org.id(),org.displayName())).toList();}
    public Source resolve(Actor actor,String kind,String id){
      return read(actor,kind,id,false);
    }
    public Source forConversation(Actor actor,String kind,String id) {
      return read(actor,kind,id,true);
    }
    private Source read(Actor actor,String kind,String id,boolean readOnly) {
      try{return switch(kind){
        case "CUSTOMER"->{var customer=customers.requireReadable(actor,id);yield new Source(kind,id,customer.name(),customer.version(),customer.companyId(),List.of(),true);}
        case "CONTRACT"->{var contract=readOnly?contracts.readOnlyItem(actor,id):contracts.item(actor,id);yield new Source(kind,id,contract.title(),contract.revision(),contract.customerId(),List.of(),true);}
        case "PROJECT"->{var project=readOnly?projects.forConversation(actor,id):projects.view(actor,id).project();yield new Source(kind,id,project.information().name(),project.version(),project.information().customerId(),project.contracts().stream().map(link->link.contractId()).toList(),true);}
        default->throw new IllegalArgumentException("发票关联类型无效");
      };}catch(AccessDenied|CustomerDirectory.Missing|ContractManagement.Missing|ProjectReferences.Missing missing){throw new InvoiceSources.Unavailable();}
    }
  };}
  @Bean Invoices invoices(InvoiceStore store,InvoiceSources sources,ResourceAccess access,OriginalFiles originals,Clock clock){return new Invoices(store,sources,access,originals,clock.withZone(java.time.ZoneId.of("Asia/Shanghai")));}
}
