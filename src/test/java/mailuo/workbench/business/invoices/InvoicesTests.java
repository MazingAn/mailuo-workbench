package mailuo.workbench.business.invoices;

import static org.junit.jupiter.api.Assertions.*;
import java.io.*;
import java.nio.file.Path;
import java.time.*;
import java.util.*;
import mailuo.workbench.business.invoices.api.InvoiceFile.*;
import mailuo.workbench.business.invoices.application.Invoices;
import mailuo.workbench.business.invoices.port.out.*;
import mailuo.workbench.platform.evidence.adapter.out.fs.FileOriginalStore;
import mailuo.workbench.platform.identity.api.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class InvoicesTests {
  @TempDir Path originals;
  final Clock clock=Clock.fixed(Instant.parse("2026-11-26T12:00:00Z"),ZoneOffset.UTC);
  final Actor clerk=new Actor("clerk",false,Set.of(Invoices.READ,Invoices.MANAGE));
  final Actor finance=new Actor("finance",false,Set.of(Invoices.READ,Invoices.MANAGE,Invoices.CONFIRM));
  boolean allowed=true,linked=true,available=true;
  final Map<String,InvoiceStore.Stored> rows=new HashMap<>();
  final InvoiceStore store=new InvoiceStore(){
    public Optional<Stored> find(String id){return Optional.ofNullable(rows.get(id));}
    public List<Stored> page(Scopes scopes,Filter filter,int offset,int limit){return List.copyOf(rows.values());}
    public boolean save(Stored row,long expected){var old=rows.get(row.invoice().id());if(old==null?expected!=0:old.invoice().version()!=expected)return false;rows.put(row.invoice().id(),row);return true;}
  };
  final ResourceAccess access=new ResourceAccess(){
    public boolean permits(Actor actor,String action,String org,String person){return allowed&&org.equals("sales")&&actor.hasPermission(action);}
    public void require(Actor actor,String action,String org,String person){if(!permits(actor,action,org,person))throw new AccessDenied();}
  };
  final InvoiceSources sources=new InvoiceSources(){
    public List<Department> departments(){return List.of(new Department("sales","市场销售部"));}
    public Source resolve(Actor actor,String kind,String id){if(!available)throw new Unavailable();return new Source(kind,id,kind+"资料",1,kind.equals("CUSTOMER")?null:"customer",kind.equals("PROJECT")&&linked?List.of("contract"):List.of(),true);}
  };
  Invoices service()throws IOException{return new Invoices(store,sources,access,new FileOriginalStore(originals),clock);}
  Data data(String net,String tax,String gross,boolean credit,Links links){return new Data(Direction.SALES,credit,"1001",null,"2026-11-25","销售单位","购买单位",net,tax,gross,"CNY",null,links);}
  Data complete(){return data("100.00","6.00","106.00",false,new Links("customer","contract","project"));}
  @Test void decimalDatesSignsAndTotalsAreValidatedWithoutFloatingPoint(){
    assertEquals("106.00",complete().grossAmount());
    assertThrows(IllegalArgumentException.class,()->data("100","6","105",false,new Links(null,null,null)));
    assertThrows(IllegalArgumentException.class,()->data("1E1000000000","0","0",false,new Links(null,null,null)));
    assertThrows(IllegalArgumentException.class,()->data("-100","-6","-106",false,new Links(null,null,null)));
    assertEquals("-106.00",data("-100","-6","-106",true,new Links(null,null,null)).grossAmount());
    assertThrows(IllegalArgumentException.class,()->data("100.001","0","100.001",false,new Links(null,null,null)));
    assertThrows(IllegalArgumentException.class,()->new Data(Direction.SALES,false,null,null,"2026-02-30",null,null,null,null,null,null,null,null));
  }
  @Test void registrationNeedsIndependentFinancePermissionAndConfirmedProjectContract()throws Exception{
    var invoices=service();var draft=invoices.save(clerk,"i",new Save(0,"sales",complete(),false));assertEquals(Status.DRAFT,draft.invoice().status());
    assertThrows(AccessDenied.class,()->invoices.save(clerk,"i",new Save(1,"sales",complete(),true)));
    linked=false;assertThrows(IllegalArgumentException.class,()->invoices.save(finance,"i",new Save(1,"sales",complete(),true)));assertEquals(Status.DRAFT,invoices.view(finance,"i").invoice().status());
    linked=true;var registered=invoices.save(finance,"i",new Save(1,"sales",complete(),true));assertEquals(Status.RECORDED,registered.invoice().status());assertEquals("finance",registered.invoice().confirmedBy());
    assertEquals(registered,invoices.save(finance,"i",new Save(1,"sales",complete(),true)));
    assertThrows(IllegalStateException.class,()->invoices.save(finance,"i",new Save(2,"sales",complete(),false)));
    var voided=invoices.voidInvoice(finance,"i",new VoidInput(2,"票面资料错误"));assertEquals(Status.VOIDED,voided.invoice().status());assertEquals("106.00",voided.invoice().data().grossAmount());assertEquals(registered.invoice().confirmedAt(),voided.invoice().confirmedAt());
    assertEquals(voided,invoices.voidInvoice(finance,"i",new VoidInput(2,"票面资料错误")));
  }
  @Test void lostResponseRetryIsIdempotentButStaleEditsAndRevocationAreNotBypassed()throws Exception{
    var invoices=service();var saved=invoices.save(clerk,"i",new Save(0,"sales",complete(),false));assertEquals(saved,invoices.save(clerk,"i",new Save(0,"sales",complete(),false)));
    var changed=new Data(Direction.SALES,false,"1002",null,"2026-11-25","销售单位","购买单位","200","12","212","CNY",null,complete().links());
    assertThrows(IllegalStateException.class,()->invoices.save(clerk,"i",new Save(0,"sales",changed,false)));
    available=false;assertTrue(invoices.view(clerk,"i").sources().stream().noneMatch(Source::available));assertThrows(IllegalArgumentException.class,()->invoices.save(clerk,"i",new Save(1,"sales",changed,false)));
    allowed=false;assertThrows(Missing.class,()->invoices.view(clerk,"i"));assertThrows(AccessDenied.class,()->invoices.save(clerk,"i",new Save(1,"sales",changed,false)));
  }
  @Test void uploadedOriginalsUseHashVersionAndCurrentInvoiceRights()throws Exception{
    var invoices=service();invoices.save(clerk,"i",new Save(0,"sales",complete(),false));byte[] bytes="发票验收原件".getBytes(java.nio.charset.StandardCharsets.UTF_8);
    var view=invoices.upload(clerk,"i",1,"invoice.txt",new ByteArrayInputStream(bytes));assertEquals(2,view.invoice().version());var attachment=view.invoice().attachments().getFirst();
    try(var original=invoices.original(clerk,"i",attachment.id())){assertArrayEquals(bytes,original.readAllBytes());}
    assertThrows(IllegalStateException.class,()->invoices.upload(clerk,"i",1,"other.txt",new ByteArrayInputStream(bytes)));
    assertThrows(IllegalArgumentException.class,()->invoices.upload(clerk,"i",2,"../invoice.txt",new ByteArrayInputStream(bytes)));
    allowed=false;assertThrows(Missing.class,()->invoices.original(clerk,"i",attachment.id()));
  }
}
