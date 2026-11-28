package mailuo.workbench.bootstrap.wiring;
import com.mongodb.client.MongoDatabase;
import java.time.Clock;
import java.util.*;
import mailuo.workbench.ai.conversation.api.RecordField;
import mailuo.workbench.ai.conversation.api.ResourceContext.*;
import mailuo.workbench.ai.conversation.application.*;
import mailuo.workbench.ai.conversation.port.out.*;
import mailuo.workbench.ai.conversation.adapter.out.mongo.MongoProjectConversations;
import mailuo.workbench.business.projects.application.*;
import mailuo.workbench.business.projects.api.ProjectReferences;
import mailuo.workbench.business.knowledge.application.ProjectMaterialsService;
import mailuo.workbench.business.knowledge.port.out.ProjectMaterialsStore;
import mailuo.workbench.business.contracts.application.ContractManagement;
import mailuo.workbench.business.crm.application.CrmCustomers;
import mailuo.workbench.business.crm.api.CustomerDirectory;
import mailuo.workbench.business.crm.api.CustomerCard;
import mailuo.workbench.platform.identity.api.*;
import mailuo.workbench.platform.task.application.WorkTasks;
import org.springframework.context.annotation.*;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods=false)
public class ResourceContextConfiguration {
  private static boolean matches(String query,String... values){return Arrays.stream(values).filter(Objects::nonNull).anyMatch(value->value.toLowerCase(Locale.ROOT).contains(query.toLowerCase(Locale.ROOT)));}
  private static String safe(String value){return value==null?"未填写":value;}
  private static Label label(String kind,String id,String title,String detail,long version,String... tags){return new Label(new Ref(kind,id),title,detail,List.of(tags),version);}
  private static List<Ref> invoiceDependencies(mailuo.workbench.business.invoices.application.Invoices invoices,Actor actor,String customer,String contract,String project){
    return invoices.list(actor,new mailuo.workbench.business.invoices.port.out.InvoiceStore.Filter("",customer,contract,project,mailuo.workbench.business.invoices.api.InvoiceFile.Status.RECORDED),0,3).items().stream().map(invoice->new Ref("INVOICE",invoice.id())).toList();
  }
  @Bean ResourceProvider employeeResourceProvider(mailuo.workbench.platform.directory.api.WorkplacePeople people,JsonMapper json){return new ResourceProvider(){
    public String kind(){return "EMPLOYEE";}
    private Label label(mailuo.workbench.platform.directory.api.WorkplacePeople.Person person){return ResourceContextConfiguration.label(kind(),person.id(),person.name(),"本公司员工 · "+safe(person.organizationName()),1,"员工","工作通讯录");}
    public List<Label> search(Actor actor,String query,int limit){return people.list(actor).stream()
        .filter(p->matches(query,p.name(),p.organizationName()) || p.positions().stream().anyMatch(job->matches(query,job))
            || p.managedDepartments().stream().anyMatch(department->matches(query,department)))
        .limit(limit).map(this::label).toList();}
    private mailuo.workbench.platform.directory.api.WorkplacePeople.Person person(Actor actor,String id){try{return people.require(actor,id);}catch(IllegalArgumentException missing){throw new AgentConversations.Missing();}}
    public Label describe(Actor actor,String id){return label(person(actor,id));}
    public void authorize(Actor actor,String id){person(actor,id);}
    public Summary resolve(Actor actor,String id){var person=person(actor,id);var fields=new LinkedHashMap<String,Object>();fields.put("标准姓名",person.name());fields.put("身份","本公司在职员工");fields.put("部门",safe(person.organizationName()));fields.put("当前岗位",person.positions());fields.put("负责部门",person.managedDepartments());return new Summary(label(person),"公司工作通讯录\n"+json.writeValueAsString(fields));}
  };}
  @Bean ResourceProvider projectResourceProvider(Projects projects,ProjectTemplates templates,ExecuteProjects execution,ProjectMaterialsService materials,JsonMapper json,mailuo.workbench.business.invoices.application.Invoices invoices){return new ResourceProvider(){
    public String kind(){return "PROJECT";}
    public List<Label> exact(Actor actor,List<String> terms,int limit){return projects.exactNames(actor,terms,limit).stream()
        .map(p->label(kind(),p.id(),p.name(),p.templateId(),p.version(),"项目",p.status().name())).toList();}
    public Label describe(Actor actor,String id){try{var p=projects.requireReadable(actor,id);return label(kind(),id,p.information().name(),p.template().name(),p.version(),"项目",p.information().status().name());}catch(ProjectReferences.Missing missing){throw new AgentConversations.Missing();}}
    public void authorize(Actor actor,String id){try{projects.requireReadable(actor,id);}catch(ProjectReferences.Missing missing){throw new AgentConversations.Missing();}}
    public List<Label> search(Actor actor,String query,int limit){var result=new ArrayList<Label>();for(int offset=0;result.size()<limit;){var page=projects.list(actor,null,offset,100);for(var p:page.items()){var name=templates.list().stream().filter(t->t.id().equals(p.templateId())).map(t->t.name()).findFirst().orElse(p.templateId());if(matches(query,p.name(),name,p.status().name()))result.add(label(kind(),p.id(),p.name(),name,p.version(),"项目",name,p.status().name()));if(result.size()>=limit)break;}if(!page.hasMore())break;offset=page.nextOffset();}return result;}
    public Summary primary(Actor actor,String id){return project(actor,id,false);}
    public Optional<Summary> field(Actor actor,String id,RecordField field){
      try {
        var record=projects.requireReadable(actor,id);
        return RegisteredRecordFields.project(id,record.information().name(),execution.open(actor,id),field);
      } catch(ProjectReferences.Missing missing){throw new AgentConversations.Missing();}
    }
    public Summary resolve(Actor actor,String id){return project(actor,id,true);}
    private Summary project(Actor actor,String id,boolean related){try{var p=related?projects.forConversation(actor,id):projects.requireReadable(actor,id);var plan=execution.open(actor,id);var dependencies=new ArrayList<Ref>();
      if(related)p.contracts().stream().limit(5).forEach(link->dependencies.add(new Ref("CONTRACT",link.contractId())));
      String knowledge="";try{if(related)materials.searchLabels(actor,Set.of(id),"",3).stream().limit(3).forEach(doc->dependencies.add(new Ref("DOCUMENT",doc.id())));var review=materials.review(actor,id);if(review.published())knowledge="\n已核对的项目复盘："+json.writeValueAsString(review);}catch(AccessDenied denied){}
      var fields=new LinkedHashMap<String,String>();for(var field:p.template().fields())fields.put(field.label(),p.information().values().get(field.code()));for(var field:p.information().customFields())fields.put(field.label(),p.information().values().get(field.code()));
      var phases=plan.plan().steps().stream().map(step->{var data=new LinkedHashMap<String,Object>();data.put("阶段",step.title());data.put("状态",step.state());data.put("计划日期",step.plannedOn());data.put("实际日期",step.completedOn());data.put("完成依据",step.evidence());data.put("说明",step.note());return data;}).toList();
      if(related && p.information().customerId()!=null)dependencies.add(new Ref("CUSTOMER",p.information().customerId()));
      if(related)dependencies.addAll(invoiceDependencies(invoices,actor,null,null,id));
      String note=related?"\n关联来源按当前授权另行提供；项目引用最多自动带入5份合同、3份最新资料及3张已确认发票，可单独补充引用。发票不代表已收付款。":"";
      return new Summary(label(kind(),id,p.information().name(),p.template().name(),p.version(),"项目",plan.state()),"当前项目："+p.information().name()+"\n档案状态："+p.information().status()+"\n执行状态："+plan.state()+"；进度："+plan.progress()+"%；当前阶段："+safe(plan.nextStepId())+"\n当前阶段计划："+json.writeValueAsString(phases)+"\n项目基本信息："+json.writeValueAsString(fields)+knowledge+note,dependencies);
    }catch(ProjectReferences.Missing missing){throw new AgentConversations.Missing();}}
  };}
  @Bean ResourceProvider contractResourceProvider(ContractManagement contracts,Projects projects,ExecuteProjects execution,JsonMapper json,mailuo.workbench.business.invoices.application.Invoices invoices){return new ResourceProvider(){
    public String kind(){return "CONTRACT";}
    public List<Label> exact(Actor actor,List<String> terms,int limit){return contracts.exactNames(actor,terms,limit).stream()
        .map(item->label(kind(),item.id(),item.title(),item.number(),item.revision(),"合同",item.fulfillmentStatus().name())).toList();}
    public Label describe(Actor actor,String id){try{var item=contracts.readOnlyItem(actor,id);return label(kind(),id,item.title(),item.number(),item.revision(),"合同",item.fulfillmentStatus().name());}catch(ContractManagement.Missing missing){throw new AgentConversations.Missing();}}
    public void authorize(Actor actor,String id){describe(actor,id);}
    public List<Label> search(Actor actor,String query,int limit){var result=new ArrayList<Label>();for(int offset=0;result.size()<limit;offset+=100){var page=contracts.list(actor,offset,100,false);for(var item:page){if(matches(query,item.title(),item.number(),item.fulfillmentStatus().name()))result.add(label(kind(),item.id(),item.title(),item.number(),item.revision(),"合同",item.fulfillmentStatus().name()));if(result.size()>=limit)break;}if(page.size()<100)break;}return result;}
    public Summary primary(Actor actor,String id){return contract(actor,id,false);}
    public Optional<SigningCustomer> signingCustomer(Actor actor, String id) {
      try {
        return contracts.signingCustomer(actor,id).map(customer -> {
          var ref = new Ref("CUSTOMER",customer.id());
          var label = new Label(new Ref(kind(),id),"合同登记签约客户","合同台账",List.of(),AmountEvidenceVersion.of(List.of(customer.id())));
          return new SigningCustomer(ref,new Summary(label,"合同台账登记的签约客户为「" + customer.name() + "」。"));
        });
      } catch (ContractManagement.Missing | CustomerDirectory.Missing missing) { throw new AgentConversations.Missing(); }
    }
    public Optional<Summary> field(Actor actor,String id,RecordField field){
      try {
        if (field == RecordField.SIGNING_CUSTOMER) return signingCustomer(actor,id).map(SigningCustomer::relation);
        if (field == RecordField.LINKED_PROJECTS) {
          var contract=describe(actor,id);
          var visible=execution.confirmedProgressForConversation(actor,id);
          return Optional.of(RegisteredRecordFields.linkedProjects(contract,visible));
        }
        var facts=contracts.resourceFacts(actor,id);
        return facts.item().canViewDraft() ? RegisteredRecordFields.contract(id,facts.item().title(),facts.intake(),field) : Optional.empty();
      } catch(ContractManagement.Missing | ProjectReferences.Missing missing){throw new AgentConversations.Missing();}
    }
    public Summary resolve(Actor actor,String id){return contract(actor,id,true);}
    private Summary contract(Actor actor,String id,boolean related){try{var facts=contracts.resourceFacts(actor,id);var item=facts.item();var fields=new LinkedHashMap<String,Object>();fields.put("编号",item.number());fields.put("合同名称",item.title());fields.put("签署日期",item.signedOn());fields.put("履约状态",item.fulfillmentStatus());fields.put("材料状态",item.status());
      if(item.canViewDraft())fields.put("录入摘要",facts.intake());
      if(item.canFinance())fields.put("财务摘要",facts.finance());
      if(item.canTechnical())fields.put("技术摘要",facts.technical());
      var dependencies=new ArrayList<Ref>();
      if(related){dependencies.add(new Ref("CUSTOMER",item.customerId()));
        projects.relatedIds(actor,null,id,3).forEach(projectId->dependencies.add(new Ref("PROJECT",projectId)));
        dependencies.addAll(invoiceDependencies(invoices,actor,null,id,null));}
      return new Summary(label(kind(),id,item.title(),item.number(),item.revision(),"合同",item.fulfillmentStatus().name()),json.writeValueAsString(fields),dependencies);
    }catch(ContractManagement.Missing missing){throw new AgentConversations.Missing();}}
  };}
  @Bean ResourceProvider documentResourceProvider(Projects projects,ProjectMaterialsService materials,ProjectMaterialsStore store){return new ResourceProvider(){
    public String kind(){return "DOCUMENT";}
    public Label describe(Actor actor,String id){var stored=store.document(id).orElseThrow(AgentConversations.Missing::new);try{var doc=materials.document(actor,stored.document().projectId(),id);return label(kind(),id,doc.title(),doc.filename(),doc.version(),doc.tags().toArray(String[]::new));}catch(ProjectReferences.Missing|IllegalArgumentException missing){throw new AgentConversations.Missing();}}
    public void authorize(Actor actor,String id){var stored=store.document(id).orElseThrow(AgentConversations.Missing::new);try{materials.document(actor,stored.document().projectId(),id);}catch(ProjectReferences.Missing|IllegalArgumentException missing){throw new AgentConversations.Missing();}}
    public List<Label> search(Actor actor,String query,int limit){var names=new LinkedHashMap<String,String>();for(int offset=0;;){var page=projects.list(actor,null,offset,100);for(var project:page.items()){try{materials.requireReadable(actor,project.id());names.put(project.id(),project.name());}catch(AccessDenied|ProjectReferences.Missing denied){}}if(!page.hasMore())break;offset=page.nextOffset();}var result=new ArrayList<Label>();var ids=new ArrayList<>(names.keySet());for(int offset=0;offset<ids.size()&&result.size()<limit;offset+=500){var batch=new HashSet<>(ids.subList(offset,Math.min(offset+500,ids.size())));for(var doc:materials.searchLabels(actor,batch,query,limit-result.size()))result.add(label(kind(),doc.id(),doc.title(),names.get(doc.projectId())+" · "+doc.filename(),doc.version(),doc.tags().toArray(String[]::new)));}return result;}
    public Summary resolve(Actor actor,String id){var stored=store.document(id).orElseThrow(AgentConversations.Missing::new);try{var doc=materials.document(actor,stored.document().projectId(),id);return new Summary(label(kind(),id,doc.title(),doc.filename(),doc.version(),doc.tags().toArray(String[]::new)),"人工摘要："+safe(doc.summary())+"\n来源："+doc.filename()+"\n正文节选："+doc.excerpt()+"\n提取说明："+safe(doc.extractionNote()));}catch(ProjectReferences.Missing|IllegalArgumentException missing){throw new AgentConversations.Missing();}}
  };}
  @Bean ResourceProvider customerResourceProvider(CrmCustomers customers,mailuo.workbench.business.crm.application.CustomerRelationships relationships,mailuo.workbench.business.workforce.application.CustomerFollowUpHistory history,Projects projects,mailuo.workbench.platform.directory.api.DirectoryRoster directory,JsonMapper json,mailuo.workbench.business.invoices.application.Invoices invoices){return new ResourceProvider(){
    public String kind(){return "CUSTOMER";}
    public List<Label> exact(Actor actor,List<String> terms,int limit){return customers.exactNames(actor,terms,limit).stream()
        .map(card->label(kind(),card.id(),card.name(),safe(card.customerNumber()),card.version(),"客户",card.type().name())).toList();}
    public Label describe(Actor actor,String id){try{var card=customers.requireReadable(actor,id);return label(kind(),id,card.name(),safe(card.customerNumber()),card.version(),"客户",card.type().name());}catch(CustomerDirectory.Missing unavailable){throw new AgentConversations.Missing();}}
    public void authorize(Actor actor,String id){describe(actor,id);}
    public List<Label> search(Actor actor,String query,int limit){return customers.search(actor,query,0,Math.min(limit,100)).items().stream().map(card->label(kind(),card.id(),card.name(),safe(card.customerNumber()),card.version(),"客户",card.type().name())).toList();}
    public Summary primary(Actor actor,String id){return customer(actor,id,false);}
    public Optional<Summary> field(Actor actor,String id,RecordField field) {
      if (field != RecordField.CUSTOMER_IDENTITY) return Optional.empty();
      try {
        var card = customers.requireReadable(actor,id);
        var department = directory.findOrganization(card.organizationId()).map(org -> org.displayName()).orElse("当前无法核对");
        var company = card.companyId() == null ? Optional.<CustomerCard>empty() : customers.affiliatedCompany(actor,id,false);
        var name = card.type() == CustomerCard.Type.PERSON ? "自然人客户" : "单位客户";
        var number = card.customerNumber() == null || card.customerNumber().isBlank() ? "未登记" : card.customerNumber();
        var text = new StringBuilder("客户标准名称：").append(card.name()).append("\n客户编号：").append(number)
            .append("\n客户类型：").append(name).append("\n管理部门：").append(department);
        if (card.type() == CustomerCard.Type.PERSON) text.append("\n归口单位：").append(card.companyId() == null ? "未登记" :
            company.map(CustomerCard::name).orElse("当前不可读取"));
        var version = AmountEvidenceVersion.of(List.of(card.organizationId(),company.map(CustomerCard::id).orElse("")));
        var label = new Label(new Ref(kind(),id),card.name(),"CRM 客户基本身份",List.of("客户"),version);
        return Optional.of(new Summary(label,text.toString()));
      } catch (CustomerDirectory.Missing missing) { throw new AgentConversations.Missing(); }
    }
    public Summary resolve(Actor actor,String id){return customer(actor,id,true);}
    private Summary customer(Actor actor,String id,boolean related){try{
      var card=customers.requireReadable(actor,id);var fields=new LinkedHashMap<String,Object>();var dependencies=new ArrayList<Ref>();
      fields.put("客户标准姓名或名称",card.name());fields.put("客户类型",card.type()==mailuo.workbench.business.crm.api.CustomerCard.Type.PERSON?"自然人客户":"单位客户");fields.put("客户编号",card.customerNumber());
      fields.put("负责部门",directory.findOrganization(card.organizationId()).map(org->org.displayName()).orElse("未填写"));
      if (card.type() == mailuo.workbench.business.crm.api.CustomerCard.Type.PERSON) {
        if (card.companyId() == null) fields.put("归口单位", "未登记");
        else {
          var company = customers.affiliatedCompany(actor, id, false);
          fields.put("归口单位", company.map(mailuo.workbench.business.crm.api.CustomerCard::name).orElse("当前不可读取"));
          if (related) company.ifPresent(unit -> dependencies.add(new Ref("CUSTOMER", unit.id())));
        }
      }
      fields.put("别称",card.aliases());fields.put("联系人",card.contactName());fields.put("电话",card.phone());fields.put("邮箱",card.email());fields.put("备注",card.notes());fields.put("档案状态",card.enabled()?"启用":"停用");
      var graph=relationships.readForConversation(actor,id,related);var names=new HashMap<String,String>();graph.nodes().forEach(node->names.put(node.id(),node.name()));
      fields.put("客户负责人",graph.edges().stream().filter(edge->edge.type()==mailuo.workbench.business.crm.api.CustomerGraph.EdgeType.OWNER).map(edge->names.get(edge.fromId())).toList());
      fields.put("协作员工",graph.edges().stream().filter(edge->edge.type()==mailuo.workbench.business.crm.api.CustomerGraph.EdgeType.COLLABORATOR).map(edge->names.get(edge.fromId())).toList());
      graph.nodes().stream().filter(node->node.type()==mailuo.workbench.business.crm.api.CustomerGraph.NodeType.CONTRACT).limit(3).forEach(node->dependencies.add(new Ref("CONTRACT",node.id())));
      try{fields.put("最近访谈",history.read(actor,id,0,3).items().stream().map(row->{var interview=new LinkedHashMap<String,Object>();interview.put("主题",row.subject());interview.put("结果",row.outcome());interview.put("下一步",row.nextStep());interview.put("记录人",row.recordedByName());interview.put("时间",row.recordedAt());return interview;}).toList());}catch(AccessDenied denied){fields.put("最近访谈","当前无访谈读取权限");}
      if(related){projects.relatedIds(actor,id,null,3).forEach(projectId->dependencies.add(new Ref("PROJECT",projectId)));
        dependencies.addAll(invoiceDependencies(invoices,actor,id,null,null));}
      return new Summary(label(kind(),id,card.name(),safe(card.customerNumber()),card.version(),"客户",card.type().name()),json.writeValueAsString(fields),dependencies);
    }catch(CustomerDirectory.Missing missing){throw new AgentConversations.Missing();}}
  };}
  @Bean ResourceProvider invoiceResourceProvider(mailuo.workbench.business.invoices.application.Invoices invoices,JsonMapper json){return new ResourceProvider(){
    public String kind(){return "INVOICE";}
    private mailuo.workbench.business.invoices.api.InvoiceFile.View current(Actor actor,String id){try{return invoices.forConversation(actor,id);}catch(mailuo.workbench.business.invoices.api.InvoiceFile.Missing missing){throw new AgentConversations.Missing();}}
    private Label label(mailuo.workbench.business.invoices.api.InvoiceFile.Entry invoice){var data=invoice.data();return ResourceContextConfiguration.label(kind(),invoice.id(),(data.direction()==mailuo.workbench.business.invoices.api.InvoiceFile.Direction.SALES?"销售":"采购")+"发票 · "+Objects.requireNonNullElse(data.invoiceNumber(),"未编号"),safe(data.seller())+" → "+safe(data.buyer()),invoice.version(),"发票",invoice.status().name());}
    public List<Label> search(Actor actor,String query,int limit){var result=new ArrayList<Label>();for(int offset=0;result.size()<limit;){var page=invoices.list(actor,new mailuo.workbench.business.invoices.port.out.InvoiceStore.Filter(query,null,null,null,null),offset,Math.min(100,limit));page.items().forEach(row->result.add(label(row)));if(!page.hasMore())break;offset=page.nextOffset();}return result.stream().limit(limit).toList();}
    public Label describe(Actor actor,String id){return label(current(actor,id).invoice());}
    public void authorize(Actor actor,String id){current(actor,id);}
    public Summary resolve(Actor actor,String id){var view=current(actor,id);return invoice(view.invoice(),view.sources());}
    public Summary primary(Actor actor,String id){try{return invoice(invoices.primary(actor,id),null);}catch(mailuo.workbench.business.invoices.api.InvoiceFile.Missing missing){throw new AgentConversations.Missing();}}
    private Summary invoice(mailuo.workbench.business.invoices.api.InvoiceFile.Entry invoice,List<mailuo.workbench.business.invoices.api.InvoiceFile.Source> sources){var data=invoice.data();var fields=new LinkedHashMap<String,Object>();
      fields.put("资料类型",data.direction()==mailuo.workbench.business.invoices.api.InvoiceFile.Direction.SALES?"销售发票":"采购发票");fields.put("红字票",data.credit());fields.put("发票号码",data.invoiceNumber());fields.put("发票代码",data.invoiceCode());fields.put("开票日期",data.issuedOn());fields.put("销售方",data.seller());fields.put("购买方",data.buyer());fields.put("不含税金额",data.netAmount());fields.put("税额",data.taxAmount());fields.put("价税合计",data.grossAmount());fields.put("币种",data.currency());fields.put("资料状态",switch(invoice.status()){case DRAFT->"草稿未确认";case RECORDED->"已确认登记";case VOIDED->"已作废";});fields.put("作废原因",invoice.voidReason());fields.put("附件文件名",invoice.attachments().stream().map(a->a.filename()).toList());fields.put("备注",data.notes());if(sources!=null)fields.put("关联资料",sources.stream().map(s->Map.of("类型",s.kind(),"名称",s.title(),"当前可读",s.available())).toList());
      return new Summary(label(invoice),"以下是发票资料登记，不代表实际收付款或合同履约完成。\n"+json.writeValueAsString(fields),sources==null?List.of():sources.stream().filter(s->s.available()).map(s->new Ref(s.kind(),s.id())).toList());
    }
  };}
  @Bean ResourceProvider taskResourceProvider(WorkTasks tasks){return new ResourceProvider(){
    public String kind(){return "TASK";}
    private List<mailuo.workbench.platform.task.domain.WorkTask> mine(Actor actor){var result=tasks.forPerson(actor,actor.employeeId());return java.util.stream.Stream.concat(result.active().stream(),result.history().stream()).toList();}
    public List<Label> search(Actor actor,String query,int limit){return mine(actor).stream().filter(task->matches(query,task.title(),task.id())).limit(limit).map(task->label(kind(),task.id(),task.title(),task.status().name(),task.version(),"待办",task.status().name())).toList();}
    public Summary resolve(Actor actor,String id){var task=mine(actor).stream().filter(item->item.id().equals(id)).findFirst().orElseThrow(AgentConversations.Missing::new);return new Summary(label(kind(),id,task.title(),task.status().name(),task.version(),"待办"),"任务："+task.title()+"\n状态："+task.status()+"\n更新时间："+task.updatedAt());}
  };}
  @Bean ResourceProvider sopResourceProvider(mailuo.workbench.platform.workflow.api.SopDefinitions definitions,JsonMapper json){return new ResourceProvider(){
    public String kind(){return "SOP";}
    private String id(mailuo.workbench.platform.workflow.api.SopDefinition definition){return definition.id()+"@"+definition.version();}
    private Label describe(mailuo.workbench.platform.workflow.api.SopDefinition definition){return label(kind(),id(definition),definition.name(),"流程版本 "+definition.version(),definition.version(),"业务流程");}
    public List<Label> search(Actor actor,String query,int limit){return definitions.all().stream().filter(definition->matches(query,definition.id(),definition.name())).limit(limit).map(this::describe).toList();}
    public Summary resolve(Actor actor,String id){var definition=definitions.all().stream().filter(item->id(item).equals(id)).findFirst().orElseThrow(AgentConversations.Missing::new);return new Summary(describe(definition),"已发布的流程定义，仅供解释；引用不会执行流程或授予办理权限。\n"+json.writeValueAsString(definition));}
  };}
  @Bean ResourceContexts resourceContexts(List<ResourceProvider> providers,Clock clock){return new ResourceContexts(providers,clock);}
  @Bean MongoProjectConversations projectConversationStore(MongoDatabase db,JsonMapper json){return new MongoProjectConversations(db,json);}
  @Bean ProjectConversations projectConversations(ConversationSubjects subjects,ResourceContexts resources,ProjectConversationStore store,Clock clock){return new ProjectConversations(subjects,resources,store,clock);}
}
