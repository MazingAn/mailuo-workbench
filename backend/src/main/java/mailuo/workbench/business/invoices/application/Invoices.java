package mailuo.workbench.business.invoices.application;
import java.io.*;
import java.time.*;
import java.util.*;
import mailuo.workbench.business.invoices.api.InvoiceFile.*;
import mailuo.workbench.business.invoices.api.InvoiceFile;
import mailuo.workbench.business.invoices.port.out.*;
import mailuo.workbench.platform.evidence.api.OriginalFiles;
import mailuo.workbench.platform.identity.api.*;

public final class Invoices {
  public static final String READ="invoices.read",MANAGE="invoices.manage",CONFIRM="invoices.confirm";
  private final InvoiceStore store;private final InvoiceSources sources;private final ResourceAccess access;private final OriginalFiles originals;private final Clock clock;
  public Invoices(InvoiceStore store,InvoiceSources sources,ResourceAccess access,OriginalFiles originals,Clock clock){this.store=store;this.sources=sources;this.access=access;this.originals=originals;this.clock=clock;}
  public Context context(Actor actor){return new Context(sources.departments().stream().filter(org->access.permits(actor,READ,org.id(),actor.employeeId())).map(org->new Organization(org.id(),org.name(),access.permits(actor,MANAGE,org.id(),actor.employeeId()),access.permits(actor,CONFIRM,org.id(),actor.employeeId()))).toList());}
  private InvoiceStore.Stored readable(Actor actor,String id){var row=store.find(id).orElseThrow(Missing::new);if(!access.permits(actor,READ,row.invoice().organizationId(),row.invoice().ownerId()))throw new Missing();return row;}
  private void manage(Actor actor,Entry row){access.require(actor,MANAGE,row.organizationId(),row.ownerId());}
  public View view(Actor actor,String id){return view(actor,readable(actor,id).invoice());}
  public List<Source> previewLinks(Actor actor,Links links){if(context(actor).organizations().isEmpty())throw new AccessDenied();return links(actor,Objects.requireNonNullElse(links,new Links(null,null,null)),true);}
  private List<Source> links(Actor actor,Links links,boolean strict){return links(actor,links,strict,false);}
  private List<Source> links(Actor actor,Links links,boolean strict,boolean readOnly){
    var result=new ArrayList<Source>();
    String[][] refs={{"CUSTOMER",links.customerId()},{"CONTRACT",links.contractId()},{"PROJECT",links.projectId()}};
    for(var ref:refs) if(ref[1]!=null) try {
      result.add(readOnly?sources.forConversation(actor,ref[0],ref[1]):sources.resolve(actor,ref[0],ref[1]));
    } catch(InvoiceSources.Unavailable missing) {
      if(strict)throw new IllegalArgumentException("关联的客户、合同或项目当前不可访问");
      result.add(new Source(ref[0],ref[1],"当前不可读取",0,null,List.of(),false));
    }
    return result;
  }
  private List<String> issues(Data data,List<Source> refs){var result=new ArrayList<>(data.missing());var customer=refs.stream().filter(r->r.kind().equals("CUSTOMER")&&r.available()).findFirst().orElse(null);var contract=refs.stream().filter(r->r.kind().equals("CONTRACT")&&r.available()).findFirst().orElse(null);var project=refs.stream().filter(r->r.kind().equals("PROJECT")&&r.available()).findFirst().orElse(null);
    for(var source:refs)if(!source.available())result.add(source.kind()+"关联当前不可读取");
    for(var source:List.of(Optional.ofNullable(contract),Optional.ofNullable(project)))if(source.isPresent()&&source.get().customerId()!=null&&customer!=null&&!source.get().customerId().equals(customer.id())&&!source.get().customerId().equals(customer.customerId()))result.add("所选客户与"+source.get().title()+"的客户不一致");
    if(contract!=null&&project!=null&&!project.contractIds().contains(contract.id()))result.add("项目尚未人工确认关联此合同");return List.copyOf(result);
  }
  public View forConversation(Actor actor,String id){return view(actor,readable(actor,id).invoice(),true);}
  public Entry primary(Actor actor,String id){return readable(actor,id).invoice();}
  private View view(Actor actor,Entry row){return view(actor,row,false);}
  private View view(Actor actor,Entry row,boolean readOnly){var refs=links(actor,row.data().links(),false,readOnly);return new View(row,refs,issues(row.data(),refs),access.permits(actor,MANAGE,row.organizationId(),row.ownerId())&&row.status()==Status.DRAFT,access.permits(actor,CONFIRM,row.organizationId(),row.ownerId()));}
  public View save(Actor actor,String id,Save input) {
    if(id==null||!id.equals(InvoiceFile.id(id))||input==null||input.data()==null||input.version()<0)
      throw new IllegalArgumentException("发票表单无效");
    String org=InvoiceFile.id(input.organizationId());
    if(org==null||sources.departments().stream().noneMatch(o->o.id().equals(org)))
      throw new IllegalArgumentException("请选择有效归属部门");
    var old=store.find(id).orElse(null);
    var now=clock.instant();
    String owner=old==null?actor.employeeId():old.invoice().ownerId();
    access.require(actor,READ,org,owner);
    access.require(actor,MANAGE,org,owner);
    if(input.confirm())access.require(actor,CONFIRM,org,owner);
    Status next=input.confirm()?Status.RECORDED:Status.DRAFT;
    if(old!=null) {
      manage(actor,old.invoice());
      if(!old.invoice().organizationId().equals(org))throw new IllegalArgumentException("发票不能直接跨部门移动");
      if(old.invoice().version()==input.version()+1&&old.invoice().data().equals(input.data())
          &&old.invoice().status()==next&&old.invoice().updatedBy().equals(actor.employeeId()))
        return view(actor,old.invoice());
      if(old.invoice().status()!=Status.DRAFT)throw new IllegalStateException("已登记或作废的发票不可覆盖，原资料须保留");
    }
    if(old==null?input.version()!=0:old.invoice().version()!=input.version())
      throw new IllegalStateException("发票资料已有更新，请重新读取");
    var refs=links(actor,input.data().links(),true);
    var issues=issues(input.data(),refs);
    if(input.confirm()) {
      if(!issues.isEmpty())throw new IllegalArgumentException("登记前请核对："+String.join("、",issues));
      if(LocalDate.parse(input.data().issuedOn()).isAfter(LocalDate.now(clock)))throw new IllegalArgumentException("不能确认未来开票日期");
    }
    var row=new Entry(id,input.version()+1,org,owner,input.data(),next,old==null?List.of():old.invoice().attachments(),
        old==null?actor.employeeId():old.invoice().createdBy(),old==null?now:old.invoice().createdAt(),actor.employeeId(),now,
        input.confirm()?actor.employeeId():null,input.confirm()?now:null,null);
    if(!store.save(new InvoiceStore.Stored(row,old==null?Map.of():old.originals()),input.version()))
      throw new IllegalStateException("发票号码重复或资料已有更新，请核对后重试");
    return view(actor,row);
  }
  public View voidInvoice(Actor actor,String id,VoidInput input) {
    if(input==null||input.version()<0)throw new IllegalArgumentException("作废表单无效");
    var old=readable(actor,id);var row=old.invoice();
    access.require(actor,CONFIRM,row.organizationId(),row.ownerId());
    var reason=InvoiceFile.text(input.reason(),1000);
    if(reason==null)throw new IllegalArgumentException("请填写作废原因");
    if(row.status()==Status.VOIDED&&row.version()==input.version()+1&&reason.equals(row.voidReason())&&actor.employeeId().equals(row.updatedBy()))return view(actor,row);
    if(input.version()!=row.version())throw new IllegalStateException("发票已有更新");
    if(row.status()!=Status.RECORDED)throw new IllegalStateException("只有已登记的发票可以作废");
    var changed=new Entry(id,row.version()+1,row.organizationId(),row.ownerId(),row.data(),Status.VOIDED,row.attachments(),
        row.createdBy(),row.createdAt(),actor.employeeId(),clock.instant(),row.confirmedBy(),row.confirmedAt(),reason);
    if(!store.save(new InvoiceStore.Stored(changed,old.originals()),row.version()))throw new IllegalStateException("发票已有更新");
    return view(actor,changed);
  }
  public Page list(Actor actor,InvoiceStore.Filter filter,int offset,int limit){if(offset<0||offset>1_000_000||limit<1||limit>100||filter.query()!=null&&filter.query().length()>200)throw new IllegalArgumentException("发票查询范围无效");var all=new HashSet<String>();var self=new HashSet<String>();for(var org:sources.departments()){if(access.permits(actor,READ,org.id(),null))all.add(org.id());else if(access.permits(actor,READ,org.id(),actor.employeeId()))self.add(org.id());}var rows=store.page(new InvoiceStore.Scopes(all,self,actor.employeeId()),filter,offset,limit+1);var items=rows.stream().limit(limit).map(InvoiceStore.Stored::invoice).toList();return new Page(items,offset+items.size(),rows.size()>limit);}
  public View upload(Actor actor,String id,long version,String filename,InputStream stream)throws IOException{var old=readable(actor,id);var row=old.invoice();manage(actor,row);if(row.status()!=Status.DRAFT||version!=row.version())throw new IllegalStateException("请在最新发票草稿中上传原件");if(filename==null||filename.length()>240||filename.contains("/")||filename.contains("\\")||filename.chars().anyMatch(Character::isISOControl)||!filename.toLowerCase(Locale.ROOT).matches(".*\\.(pdf|png|jpe?g|xlsx|docx|txt|csv)$"))throw new IllegalArgumentException("请选择PDF、图片、Office或文字财务资料");if(row.attachments().size()>=20)throw new IllegalArgumentException("每张发票最多20份附件");var bytes=stream.readNBytes(20*1024*1024+1);if(bytes.length==0||bytes.length>20*1024*1024)throw new IllegalArgumentException("附件须为1字节至20MB");var blob=originals.put(new ByteArrayInputStream(bytes));var attachment=new Attachment(UUID.randomUUID().toString(),filename,bytes.length,blob.sha256(),actor.employeeId(),clock.instant());var attachments=new ArrayList<>(row.attachments());attachments.add(attachment);var blobs=new HashMap<>(old.originals());blobs.put(attachment.id(),blob);var changed=new Entry(id,row.version()+1,row.organizationId(),row.ownerId(),row.data(),row.status(),attachments,row.createdBy(),row.createdAt(),actor.employeeId(),clock.instant(),null,null,null);if(!store.save(new InvoiceStore.Stored(changed,blobs),row.version()))throw new IllegalStateException("发票已有更新，附件尚未登记，请重新读取");return view(actor,changed);}
  public InputStream original(Actor actor,String id,String attachmentId)throws IOException{var row=readable(actor,id);var blob=row.originals().get(attachmentId);if(blob==null)throw new IllegalArgumentException("发票附件不存在");return originals.openVerified(blob);}
}
