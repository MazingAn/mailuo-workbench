package mailuo.workbench.business.invoices;

import static org.junit.jupiter.api.Assertions.*;
import com.mongodb.client.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import mailuo.workbench.business.invoices.adapter.out.mongo.*;
import mailuo.workbench.business.invoices.api.*;
import mailuo.workbench.business.invoices.api.FinanceLedger.*;
import mailuo.workbench.business.invoices.application.*;
import mailuo.workbench.business.invoices.port.out.*;
import mailuo.workbench.platform.identity.api.*;
import mailuo.workbench.platform.identity.application.AccessControl;
import mailuo.workbench.platform.identity.application.PermissionCatalog;
import org.bson.Document;
import org.bson.types.Decimal128;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import tools.jackson.databind.json.JsonMapper;

@EnabledIfEnvironmentVariable(named="MAILUO_DIRECTORY_TEST_MONGO",matches=".+")
class CashReconciliationMongoTests {
  final Clock clock = Clock.fixed(Instant.parse("2026-11-28T12:00:00Z"),ZoneOffset.UTC);
  final String org = "finance-a", other = "finance-b", permission = CashReconciliation.PERMISSION;
  final Actor finance = actor("clerk-a",permission,AccessGrant.Scope.DEPARTMENT,org);
  final Actor outside = actor("clerk-b",permission,AccessGrant.Scope.DEPARTMENT,other);
  final Actor invoiceClerk = actor("invoices","invoices.confirm",AccessGrant.Scope.ALL,org);
  final Actor self = actor("own",permission,AccessGrant.Scope.SELF,org);
  final Actor admin = new Actor("qa-admin",true);
  MongoClient client;
  MongoDatabase database;
  MongoInvoices invoiceStore;
  MongoFinanceLedger ledger;
  CashReconciliation service;
  Invoices invoiceService;
  final InvoiceSources sources = new InvoiceSources() {
    public List<Department> departments() { return List.of(new Department(org,"甲"),new Department(other,"乙")); }
    public InvoiceFile.Source resolve(Actor actor,String kind,String id) {
      return new InvoiceFile.Source(kind,id,"测试",1,null,List.of(),true);
    }
  };
  static Actor actor(String person,String action,AccessGrant.Scope scope,String department) {
    return new Actor(person,false,Set.of(action),List.of(new Actor.Authority(Set.of(action),scope,Set.of(department))));
  }
  @BeforeEach void open() {
    client = MongoClients.create(System.getenv("MAILUO_DIRECTORY_TEST_MONGO"));
    database = client.getDatabase("mailuo_qa_cash_"+UUID.randomUUID().toString().replace("-",""));
    var json = JsonMapper.builder().build();
    invoiceStore = new MongoInvoices(database,json);
    ledger = new MongoFinanceLedger(database,json);
    var catalog = new PermissionCatalog(List.of(new PermissionModule("finance","财务",List.of(
        new PermissionModule.Permission(permission,"核销"),new PermissionModule.Permission("invoices.read","读"),
        new PermissionModule.Permission("invoices.confirm","作废")))));
    var access = new AccessControl(null,null,clock,catalog);
    service = new CashReconciliation(ledger,invoiceStore,sources,access,clock);
    invoiceService = new Invoices(invoiceStore,sources,access,null,clock);
  }
  @AfterEach void close() { try { if (database != null) database.drop(); } finally { if (client != null) client.close(); } }
  void invoice(String id,String department,InvoiceFile.Direction direction,boolean credit,String party,String currency,InvoiceFile.Status status) {
    String amount = credit ? "-100.00" : "100.00";
    var data = new InvoiceFile.Data(direction,credit,"INV-"+id,null,"2026-11-27",
        direction == InvoiceFile.Direction.SALES ? "我方" : party,direction == InvoiceFile.Direction.SALES ? party : "我方",
        amount,"0.00",amount,currency,"文书备注",new InvoiceFile.Links("customer",null,null));
    var entry = new InvoiceFile.Entry(id,1,department,"invoice-owner",data,status,List.of(),"author",clock.instant(),
        "author",clock.instant(),"author",clock.instant(),null);
    assertTrue(invoiceStore.save(new InvoiceStore.Stored(entry,Map.of()),0));
  }
  void sales(String id) { invoice(id,org,InvoiceFile.Direction.SALES,false,"企业甲","CNY",InvoiceFile.Status.RECORDED); }
  Registration receipt(String reference, String amount) {
    return new Registration(org,Direction.RECEIPT,"2026-11-27",reference,"企业甲","cny",amount,null);
  }
  @Test void receiptReusesActualBankFlowAcrossInvoicesAndReplaysRequests() {
    sales("a"); sales("b");
    var entry = receipt("QA-BANK-1","150");
    var saved = service.register(finance,"f",entry);
    assertEquals(saved,service.register(finance,"f",entry));
    assertThrows(IllegalStateException.class,() -> service.register(finance,"f-new",entry));
    assertThrows(IllegalStateException.class,() -> service.register(finance,"f",receipt("another","5")));
    var first = service.allocate(finance,"f","one",new Allocate("a","80.12"));
    assertEquals("69.88",first.flow().remainingAmount());
    assertEquals("19.88",service.invoiceDetail(finance,"a").invoice().remainingAmount());
    assertEquals(first,service.allocate(finance,"f","one",new Allocate("a","80.12")));
    assertThrows(IllegalStateException.class,() -> service.allocate(finance,"f","one",new Allocate("a","1")));
    assertThrows(IllegalStateException.class,() -> service.allocate(finance,"f","two",new Allocate("a","19.89")));
    assertThrows(IllegalStateException.class,() -> service.allocate(finance,"f","two",new Allocate("b","70")));
    var done = service.allocate(finance,"f","two",new Allocate("b","69.88"));
    assertEquals("0.00",done.flow().remainingAmount());
    assertEquals("150.00",done.flow().allocatedAmount());
    assertEquals(2,done.allocations().size());
    assertEquals("QA-BANK-1",service.invoiceDetail(finance,"a").allocations().getFirst().reference());
    assertTrue(service.invoices(finance,org,"f","",0,10).items().isEmpty());
    assertEquals(2,invoiceService.list(admin,new InvoiceStore.Filter("",null,null,null,null),0,20).items().size());
    assertThrows(IllegalStateException.class,() -> invoiceService.voidInvoice(admin,"a",new InvoiceFile.VoidInput(1,"已核对")));
    assertThrows(IllegalStateException.class,() -> ledger.checkPersonDeletion(finance.employeeId()));
    assertThrows(IllegalStateException.class,() -> ledger.checkOrganizationDeletion(org));
  }
  @Test void purchaseCurrencyPartyAndRedCreditAreCheckedUsingAuthoritativeInvoice() {
    sales("sale");
    invoice("buy",org,InvoiceFile.Direction.PURCHASE,false,"供方","CNY",InvoiceFile.Status.RECORDED);
    invoice("curr",org,InvoiceFile.Direction.PURCHASE,false,"供方","USD",InvoiceFile.Status.RECORDED);
    invoice("party",org,InvoiceFile.Direction.PURCHASE,false,"另一公司","CNY",InvoiceFile.Status.RECORDED);
    invoice("red",org,InvoiceFile.Direction.PURCHASE,true,"供方","CNY",InvoiceFile.Status.RECORDED);
    invoice("draft",org,InvoiceFile.Direction.PURCHASE,false,"供方","CNY",InvoiceFile.Status.DRAFT);
    invoice("old-void",org,InvoiceFile.Direction.PURCHASE,false,"供方","CNY",InvoiceFile.Status.VOIDED);
    database.getCollection("invoices").updateOne(new Document("_id","old-void"),new Document("$unset",new Document("cashInvoiceId","").append("cashInvoiceIdBefore","")));
    var payment = new Registration(org,Direction.PAYMENT,"2026-11-28","D001","供方","CNY","100",null);
    service.register(finance,"p",payment);
    assertEquals(List.of("buy"),service.invoices(finance,org,"p","",0,20).items().stream().map(InvoiceBalance::id).toList());
    assertTrue(service.invoices(finance,org,null,"文书备注",0,20).items().isEmpty());
    assertEquals(List.of("red"),service.invoices(finance,org,null,"INV-red",0,20).items().stream().map(InvoiceBalance::id).toList());
    assertTrue(service.invoices(finance,org,null,"",0,2).hasMore());
    assertEquals("100.00",service.invoiceDetail(finance,"red").invoice().remainingAmount());
    for (String id : List.of("sale","curr","party","red"))
      assertThrows(IllegalArgumentException.class,() -> service.allocate(finance,"p","n",new Allocate(id,"1")));
    for (String id : List.of("draft","old-void"))
      assertThrows(FinanceLedger.Missing.class,() -> service.allocate(finance,"p","n",new Allocate(id,"1")));
    var done = service.allocate(finance,"p","n",new Allocate("buy","100"));
    assertEquals("0.00",done.flow().remainingAmount());
    assertEquals("0.00",service.invoiceDetail(finance,"buy").invoice().remainingAmount());
  }
  @Test void departmentAuthorizationIsIndependentOfInvoiceClerkAndSelfGrant() {
    sales("a");
    service.register(finance,"f",receipt("REF","100"));
    assertEquals(List.of(org),service.context(finance).organizations().stream().map(Organization::id).toList());
    for (var caller : List.of(outside,invoiceClerk,self)) {
      assertThrows(AccessDenied.class,() -> service.register(caller,"new",receipt("DENIED","3")));
      assertThrows(AccessDenied.class,() -> service.flows(caller,org,0,20));
      assertThrows(AccessDenied.class,() -> service.invoices(caller,org,null,"",0,20));
      assertThrows(FinanceLedger.Missing.class,() -> service.flowDetail(caller,"f"));
      assertThrows(FinanceLedger.Missing.class,() -> service.invoiceDetail(caller,"a"));
      assertThrows(FinanceLedger.Missing.class,() -> service.allocate(caller,"f","n",new Allocate("a","1")));
    }
    invoice("foreign",other,InvoiceFile.Direction.SALES,false,"企业甲","CNY",InvoiceFile.Status.RECORDED);
    assertThrows(FinanceLedger.Missing.class,() -> service.allocate(admin,"f","n",new Allocate("foreign","50")));
    assertThrows(FinanceLedger.Missing.class,() -> service.invoices(admin,other,"f","",0,20));
    assertEquals(0,service.flowDetail(finance,"f").allocations().size());
  }
  List<Boolean> race(Runnable a,Runnable b) throws Exception {
    var start = new CyclicBarrier(2);
    try (var pool = Executors.newFixedThreadPool(2)) {
      var work = new ArrayList<Future<Boolean>>();
      for (var task : List.of(a,b)) work.add(pool.submit(() -> {
        start.await(5,TimeUnit.SECONDS);
        try { task.run(); return true; }
        catch (IllegalStateException | FinanceLedger.Missing conflict) { return false; }
      }));
      return List.of(work.get(0).get(10,TimeUnit.SECONDS),work.get(1).get(10,TimeUnit.SECONDS));
    }
  }
  static void oneWins(List<Boolean> results) { assertEquals(1,Collections.frequency(results,true)); }
  @Test void concurrentFlowsAndInvoicesCannotExceedEitherBalanceOrDuplicateReplay() throws Exception {
    sales("a"); sales("b"); sales("c"); sales("d");
    for (String id : List.of("f1","f2","f3","f4")) service.register(finance,id,receipt(id,"100"));
    oneWins(race(() -> service.allocate(finance,"f1","r1",new Allocate("a","60")),
        () -> service.allocate(finance,"f1","r2",new Allocate("b","60"))));
    oneWins(race(() -> service.allocate(finance,"f2","r3",new Allocate("c","60")),
        () -> service.allocate(finance,"f3","r4",new Allocate("c","60"))));
    assertEquals(List.of(true,true),race(() -> service.allocate(finance,"f4","one",new Allocate("d","100")),
        () -> service.allocate(finance,"f4","one",new Allocate("d","100"))));
    assertEquals("40.00",service.flowDetail(finance,"f1").flow().remainingAmount());
    assertEquals("40.00",service.invoiceDetail(finance,"c").invoice().remainingAmount());
    assertEquals(1,service.flowDetail(finance,"f4").allocations().size());
  }
  @Test void concurrentVoidAndFirstAllocationContendOnSameDatabaseKey() throws Exception {
    for (int i=0;i<8;i++) {
      String id="race"+i;
      sales(id);
      service.register(finance,id,receipt(id,"100"));
      oneWins(race(() -> invoiceService.voidInvoice(admin,id,new InvoiceFile.VoidInput(1,"重新开票")),
          () -> service.allocate(finance,id,"post",new Allocate(id,"100"))));
      var status = invoiceStore.find(id).orElseThrow().invoice().status();
      assertEquals(status == InvoiceFile.Status.VOIDED ? "100.00" : "0.00",service.flowDetail(finance,id).flow().remainingAmount());
    }
  }
  @Test void immutablePostingRejectsStaleBalancesAtDatabaseEvenWithoutWorkstationLock() {
    var zero = FinanceStore.Balance.EMPTY;
    var first = new Allocation("a","flow","R","inv","I","5.00","person",clock.instant());
    assertTrue(ledger.append(first,zero,zero));
    assertFalse(ledger.append(new Allocation("b","flow","R","other-inv","I2","4.00","person",clock.instant()),zero,zero));
    assertFalse(ledger.append(new Allocation("c","other-flow","R2","inv","I","4.00","person",clock.instant()),zero,zero));
    assertEquals("5.00",ledger.allocated(FinanceStore.Side.INVOICE,"inv").toPlainString());
    assertEquals("0.00",ledger.allocated(FinanceStore.Side.INVOICE,"other-inv").toPlainString());
    assertEquals("0.00",ledger.allocated(FinanceStore.Side.FLOW,"other-flow").toPlainString());
  }
  @Test void positiveCentsValidDateAndRegistrationReferenceAreRequired() {
    for (String invalid : List.of("0","-1","3.456","1e10","100000000000000")) {
      assertThrows(IllegalArgumentException.class,() -> receipt("ref",invalid));
      assertThrows(IllegalArgumentException.class,() -> new Allocate("invoice",invalid));
    }
    assertThrows(IllegalArgumentException.class,() -> receipt("","100"));
    assertThrows(IllegalArgumentException.class,() -> service.register(finance," invalid ",receipt("QA","100")));
    assertThrows(IllegalArgumentException.class,() -> service.register(finance,"early",new Registration(
        org,Direction.RECEIPT,"2026-12-01","not-yet","客商","CNY","100",null)));
  }
  @Test void reversalKeepsOriginalReceiptAndCanAllocateSameMoneyToCorrectInvoice() {
    sales("wrong"); sales("right");
    service.register(finance,"f",receipt("REF","100"));
    var original = service.allocate(finance,"f","applied",new Allocate("wrong","72.30")).allocations().getFirst();
    var reason = new Reverse("选错发票，转核相同客户另一笔交易");
    for (var forbidden : List.of(self,outside,invoiceClerk))
      assertThrows(FinanceLedger.Missing.class,() -> service.reverse(forbidden,"f","applied","new",reason));
    assertThrows(IllegalArgumentException.class,() -> new Reverse(" "));
    assertThrows(IllegalArgumentException.class,() -> new Reverse("错".repeat(501)));
    assertThrows(tools.jackson.core.JacksonException.class,() -> JsonMapper.builder().build().readValue(
        "{\"reason\":\"部分冲正\",\"amount\":\"0.01\"}",Reverse.class));
    var result = service.reverse(finance,"f","applied","reverted",reason);
    assertEquals(result,service.reverse(finance,"f","applied","reverted",reason));
    assertEquals("100.00",result.flow().remainingAmount());
    assertEquals("0.00",result.flow().allocatedAmount());
    assertEquals(original,result.allocations().get(1));
    var correction = result.allocations().getFirst();
    assertEquals(PostingKind.REVERSAL,correction.kind());
    assertEquals("applied",correction.originalAllocationId());
    assertEquals("72.30",correction.amount()); assertEquals(reason.reason(),correction.reason());
    assertEquals(finance.employeeId(),correction.createdBy());
    assertEquals(result.allocations(),service.invoiceDetail(finance,"wrong").allocations());
    assertEquals("100.00",service.invoiceDetail(finance,"wrong").invoice().remainingAmount());
    assertThrows(IllegalStateException.class,() -> service.reverse(finance,"f","applied","another",reason));
    assertThrows(IllegalStateException.class,() -> service.reverse(finance,"f","applied","reverted",new Reverse("另一个原因")));
    assertThrows(IllegalArgumentException.class,() -> service.reverse(finance,"f","reverted","second",reason));
    assertThrows(IllegalStateException.class,() -> service.allocate(finance,"f","reverted",new Allocate("wrong","72.30")));
    assertThrows(IllegalStateException.class,() -> invoiceService.voidInvoice(admin,"wrong",new InvoiceFile.VoidInput(1,"重新开票")));
    var fixed = service.allocate(finance,"f","fixed",new Allocate("right","100"));
    assertEquals("0.00",fixed.flow().remainingAmount());
    assertEquals(3,fixed.allocations().size());
    assertEquals("100.00",service.invoiceDetail(finance,"right").invoice().allocatedAmount());
    assertEquals("0.00",service.invoiceDetail(finance,"wrong").invoice().allocatedAmount());
  }
  @Test void bothRefundDirectionsRequireMatchingCreditPartyCurrencyAndRestoreAbsoluteBalance() {
    for (var direction : List.of(Direction.CUSTOMER_REFUND,Direction.SUPPLIER_REFUND)) {
      var purchase = direction == Direction.SUPPLIER_REFUND;
      var side = purchase ? InvoiceFile.Direction.PURCHASE : InvoiceFile.Direction.SALES;
      var opposite = purchase ? InvoiceFile.Direction.SALES : InvoiceFile.Direction.PURCHASE;
      String id = direction.name(), party = "退款单位"+id;
      invoice(id,org,side,true,party,"CNY",InvoiceFile.Status.RECORDED);
      invoice(id+"blue",org,side,false,party,"CNY",InvoiceFile.Status.RECORDED);
      invoice(id+"opposite",org,opposite,true,party,"CNY",InvoiceFile.Status.RECORDED);
      invoice(id+"currency",org,side,true,party,"USD",InvoiceFile.Status.RECORDED);
      invoice(id+"party",org,side,true,"其他", "CNY",InvoiceFile.Status.RECORDED);
      service.register(finance,id,new Registration(org,direction,"2026-11-28",id,party,"CNY","120",null));
      assertEquals(List.of(id),service.invoices(finance,org,id,"",0,20).items().stream().map(InvoiceBalance::id).toList());
      for (String wrong : List.of("blue","opposite","currency","party"))
        assertThrows(IllegalArgumentException.class,() -> service.allocate(finance,id,"wrong",new Allocate(id+wrong,"1")));
      service.allocate(finance,id,"partial",new Allocate(id,"36.70"));
      assertEquals("-100.00",service.invoiceDetail(finance,id).invoice().grossAmount());
      assertEquals("63.30",service.invoiceDetail(finance,id).invoice().remainingAmount());
      assertThrows(IllegalStateException.class,() -> service.allocate(finance,id,"excess",new Allocate(id,"63.31")));
      service.allocate(finance,id,"full",new Allocate(id,"63.30"));
      assertEquals("0.00",service.invoiceDetail(finance,id).invoice().remainingAmount());
      assertTrue(service.invoices(finance,org,id,"",0,20).items().isEmpty());
      var result = service.reverse(finance,id,"partial","redo",new Reverse("退款回单选错"));
      assertEquals("56.70",result.flow().remainingAmount());
      assertEquals("36.70",service.invoiceDetail(finance,id).invoice().remainingAmount());
      assertEquals(1,service.invoices(finance,org,id,"",0,20).items().size());
    }
  }
  @Test void concurrentReversalsAndReallocationsAreAtomicAndReplayable() throws Exception {
    sales("a"); sales("b");
    service.register(finance,"f",receipt("REF","100"));
    service.allocate(finance,"f","original",new Allocate("a","100"));
    var reason = new Reverse("错票");
    assertEquals(List.of(true,true),race(() -> service.reverse(finance,"f","original","redo",reason),
        () -> service.reverse(finance,"f","original","redo",reason)));
    oneWins(race(() -> service.allocate(finance,"f","n1",new Allocate("a","100")),
        () -> service.allocate(finance,"f","n2",new Allocate("b","100"))));
    var winner = service.flowDetail(finance,"f").allocations().getFirst();
    oneWins(race(() -> service.reverse(finance,"f",winner.id(),"r1",reason),
        () -> service.reverse(finance,"f",winner.id(),"r2",reason)));
    var done = service.flowDetail(finance,"f");
    assertEquals(4,done.allocations().size());
    assertEquals(2,done.allocations().stream().filter(a -> a.kind()==PostingKind.REVERSAL).count());
    assertEquals("100.00",done.flow().remainingAmount());
    assertEquals("0.00",ledger.allocated(FinanceStore.Side.INVOICE,"a").toPlainString());
    assertEquals("0.00",ledger.allocated(FinanceStore.Side.INVOICE,"b").toPlainString());
  }
  /** Literal v1 BSON and JSON shape, without v2 fields or a serialization dependency on the current record type. */
  Document oldPosting(String request,String amount,String before,String after) {
    var doc = new Document("_id",new Document("cashFlow","f").append("request",request));
    for (String key : List.of("cashFlowId","cashInvoiceId")) {
      doc.append(key,key.equals("cashFlowId") ? "f" : "old")
          .append(key+"Before",new Decimal128(new BigDecimal(before))).append(key+"After",new Decimal128(new BigDecimal(after)));
    }
    var payload = Map.of("id",request,"flowId","f","reference","REF","invoiceId","old","invoiceNumber","INV-old",
        "amount",amount,"createdBy","clerk-a","createdAt",clock.instant().toString());
    doc.append("postingBy","clerk-a").append("posting",JsonMapper.builder().build().writeValueAsString(payload));
    database.getCollection("invoices").insertOne(doc);
    return doc;
  }
  @Test void existingPositiveOnlyPostingsSurviveUpgradeWithoutRewriteAndSupportRevisitedBalances() {
    sales("old"); service.register(finance,"f",receipt("REF","100"));
    var first = oldPosting("v1","10.00","0.00","10.00");
    var loaded = service.flowDetail(finance,"f").allocations().getFirst();
    assertEquals(PostingKind.ALLOCATION,loaded.kind()); assertNull(loaded.originalAllocationId());
    assertEquals("10.00",service.flows(finance,org,0,10).items().getFirst().allocatedAmount());
    service.reverse(finance,"f","v1","r1",new Reverse("旧回单冲正"));
    assertEquals("0.00",service.flows(finance,org,0,10).items().getFirst().allocatedAmount());
    // Even when another positive-only client appends after a reversal, later reads recover net from the previous checkpoint.
    oldPosting("v1mixed","15.00","20.00","35.00");
    assertEquals("15.00",service.flows(finance,org,0,10).items().getFirst().allocatedAmount());
    assertEquals("15.00",service.invoices(finance,org,null,"",0,10).items().getFirst().allocatedAmount());
    service.reverse(finance,"f","v1mixed","r2",new Reverse("更正第二笔"));
    var complete = service.allocate(finance,"f","new",new Allocate("old","100"));
    assertEquals("100.00",complete.flow().allocatedAmount());
    assertEquals("0.00",complete.flow().remainingAmount());
    assertEquals(5,complete.allocations().size());
    assertEquals(first,database.getCollection("invoices").find(new Document("_id",first.get("_id"))).first());
    assertEquals("150.00",ledger.balance(FinanceStore.Side.FLOW,"f").position().toPlainString());
  }
  @Nested class BankImports {
    BankStatementImports imports;
    @BeforeEach void prepareImports() { imports = new BankStatementImports(ledger,ledger,service,clock); }
    BankStatement.Row row(int number,String reference,String amount) {
      return new BankStatement.Row(number,"2026-11-27",reference,"RECEIPT","企业甲","CNY",amount,null);
    }
    BankStatement.Input input(BankStatement.Row... rows) {
      return new BankStatement.Input(org,"银行对账单.csv",List.of(rows));
    }
    List<BankStatement.Status> statuses(BankStatement.Report report) {
      return report.rows().stream().map(BankStatement.ResultRow::status).toList();
    }
    @Test void previewWritesNoCashConfirmReportsFourDirectionsAndIdenticalReimportsReuseIds() {
      var directions = List.of(Direction.RECEIPT,Direction.PAYMENT,Direction.CUSTOMER_REFUND,Direction.SUPPLIER_REFUND);
      var statement = new ArrayList<BankStatement.Row>();
      for (var direction : directions) statement.add(new BankStatement.Row(statement.size()+2,"2026-11-27","000"+direction,
          direction.name(),"企业甲","cny","10.20","银行备注"));
      var source = new BankStatement.Input(org,"流水.xlsx",statement);
      assertEquals(BankStatement.State.PREVIEW,imports.preview(finance,"b1",source).state());
      assertTrue(service.flows(finance,org,0,20).items().isEmpty());
      var receipt = imports.confirm(finance,"b1");
      assertEquals(BankStatement.State.COMPLETED,receipt.state());
      assertEquals(Collections.nCopies(4,BankStatement.Status.IMPORTED),statuses(receipt));
      assertEquals(receipt,imports.confirm(finance,"b1"));
      assertEquals(receipt,imports.report(finance,"b1"));
      for (var result : receipt.rows()) {
        var flow = service.flowDetail(finance,result.flowId());
        assertEquals("10.20",flow.flow().remainingAmount());
        assertEquals("0.00",flow.flow().allocatedAmount());
        assertEquals(result.input().direction(),flow.flow().direction().name());
        assertTrue(flow.allocations().isEmpty());
      }
      imports.preview(finance,"b2",source);
      var replay = imports.confirm(finance,"b2");
      assertEquals(Collections.nCopies(4,BankStatement.Status.DUPLICATE),statuses(replay));
      assertEquals(receipt.rows().stream().map(BankStatement.ResultRow::flowId).toList(),
          replay.rows().stream().map(BankStatement.ResultRow::flowId).toList());
      assertEquals(4,service.flows(finance,org,0,20).items().size());
    }
    @Test void manualRefsAndWithinSheetRepeatsAreComparedAfterNormalization() {
      service.register(finance,"manual",receipt("Ａ００１","10"));
      var source = input(row(2,"a001","10.00"),row(3,"００２","1.20"),row(7,"002","1.2"));
      var preview = imports.preview(finance,"b",source);
      assertEquals(List.of(BankStatement.Status.DUPLICATE,BankStatement.Status.NEW,BankStatement.Status.DUPLICATE),statuses(preview));
      assertEquals(3,preview.rows().getLast().duplicateOfRow());
      assertEquals("manual",preview.rows().getFirst().flowId());
      var done = imports.confirm(finance,"b");
      assertEquals(done.rows().get(1).flowId(),done.rows().get(2).flowId());
      assertEquals(2,service.flows(finance,org,0,20).items().size());
      var conflicting = imports.preview(finance,"bad",input(row(2,"same","3"),row(3,"SAME","5"),row(4,"clean","1"),
          row(5,"a001","9"),new BankStatement.Row(6,"2026-11-27","002","RECEIPT","企业甲","CNY","1.20","不同备注")));
      assertEquals(List.of(BankStatement.Status.CONFLICT,BankStatement.Status.CONFLICT,BankStatement.Status.NEW,
          BankStatement.Status.CONFLICT,BankStatement.Status.CONFLICT),statuses(conflicting));
      assertEquals(BankStatement.State.BLOCKED,imports.confirm(finance,"bad").state());
      assertEquals(2,service.flows(finance,org,0,20).items().size());
    }
    @Test void authoritativeFieldValidationAndConfirmationDriftBlockAllNewRows() {
      var invalid = input(row(2,"ok","1"),row(3,"precision","1.001"),row(4,"negative","-1"),
          new BankStatement.Row(5,"2026-02-30","date","PAYMENT","甲","CNY","1",null),
          new BankStatement.Row(6,"2026-11-29","future","PAYMENT","甲","CNY","1",null),
          new BankStatement.Row(7,"2026-11-27","direction","UNKNOWN","甲","CNY","1",null),
          new BankStatement.Row(8,"2026-11-27","party","PAYMENT","","CNY","1",null),
          new BankStatement.Row(9,"2026-11-27","currency","RECEIPT","甲","US","1",null));
      var blocked = imports.preview(finance,"bad",invalid);
      assertEquals(7,blocked.rows().stream().filter(r -> r.status()==BankStatement.Status.INVALID).count());
      assertFalse(imports.confirm(finance,"bad").canConfirm());
      assertTrue(service.flows(finance,org,0,20).items().isEmpty());
      var valid = input(row(2,"new","5"),row(3,"changes","10"));
      assertTrue(imports.preview(finance,"drift",valid).canConfirm());
      service.register(finance,"manual",receipt("changes","11"));
      var drift = imports.confirm(finance,"drift");
      assertEquals(BankStatement.State.BLOCKED,drift.state());
      assertEquals(List.of(BankStatement.Status.NEW,BankStatement.Status.CONFLICT),statuses(drift));
      assertEquals(1,service.flows(finance,org,0,20).items().size());
      assertThrows(IllegalArgumentException.class,() -> input(row(2,"x","1"),row(2,"y","1")));
      assertThrows(IllegalArgumentException.class,() -> new BankStatement.Input(org,"x.csv",Collections.nCopies(501,row(1,"x","1"))));
    }
    @Test void departmentAndPreviewOwnerAreRecheckedAcrossAllEndpoints() {
      var source = input(row(2,"A","1"));
      for (var denied : List.of(outside,self,invoiceClerk))
        assertThrows(AccessDenied.class,() -> imports.preview(denied,"x",source));
      var preview = imports.preview(finance,"b",source);
      assertEquals(preview,imports.preview(finance,"b",source));
      assertThrows(IllegalStateException.class,() -> imports.preview(finance,"b",input(row(2,"x","2"))));
      for (var denied : List.of(outside,self,invoiceClerk)) {
        assertThrows(FinanceLedger.Missing.class,() -> imports.report(denied,"b"));
        assertThrows(FinanceLedger.Missing.class,() -> imports.confirm(denied,"b"));
      }
      var colleague=actor("other-clerk",permission,AccessGrant.Scope.DEPARTMENT,org);
      assertFalse(imports.report(colleague,"b").canConfirm());
      assertThrows(AccessDenied.class,() -> imports.confirm(colleague,"b"));
      assertTrue(service.flows(finance,org,0,20).items().isEmpty());
    }
    @Test void concurrentBatchIdsRetainOneAuthoritativeFlowAndDifferentPayloadsCannotOverwrite() throws Exception {
      var source = input(row(2,"REF","70"));
      imports.preview(finance,"a",source); imports.preview(finance,"b",source);
      assertEquals(List.of(true,true),race(() -> imports.confirm(finance,"a"),() -> imports.confirm(finance,"b")));
      var a = imports.report(finance,"a").rows().getFirst(); var b = imports.report(finance,"b").rows().getFirst();
      assertEquals(Set.of(BankStatement.Status.IMPORTED,BankStatement.Status.DUPLICATE),Set.of(a.status(),b.status()));
      assertEquals(a.flowId(),b.flowId());
      imports.preview(finance,"d",input(row(2,"DIFF","5")));
      imports.preview(finance,"e",input(row(2,"DIFF","6")));
      race(() -> imports.confirm(finance,"d"),() -> imports.confirm(finance,"e"));
      assertEquals(Set.of(BankStatement.State.BLOCKED,BankStatement.State.COMPLETED),
          Set.of(imports.report(finance,"d").state(),imports.report(finance,"e").state()));
      assertEquals(2,service.flows(finance,org,0,20).items().size());
    }
    private FinanceStore afterFirstWrite(Runnable action) {
      var called = new java.util.concurrent.atomic.AtomicBoolean();
      return (FinanceStore)java.lang.reflect.Proxy.newProxyInstance(FinanceStore.class.getClassLoader(),new Class<?>[]{FinanceStore.class},
          (proxy,method,args) -> {
            Object result;
            try { result=method.invoke(ledger,args); }
            catch(java.lang.reflect.InvocationTargetException e) { throw e.getCause(); }
            if (method.getName().equals("insertFlow") && Boolean.TRUE.equals(result) && called.compareAndSet(false,true)) action.run();
            return result;
          });
    }
    @Test void aCommittedRowWithLostAcknowledgmentIsRecoveredWithoutBookingItAgain() {
      var interrupted = new BankStatementImports(ledger,afterFirstWrite(() -> {throw new IllegalStateException("QA 中断回执");}),service,clock);
      var source = input(row(2,"first","5"),row(3,"second","8"));
      interrupted.preview(finance,"b",source);
      assertThrows(IllegalStateException.class,() -> interrupted.confirm(finance,"b"));
      var partial = imports.report(finance,"b");
      assertEquals(BankStatement.State.PROCESSING,partial.state());
      assertEquals(List.of(BankStatement.Status.IMPORTED,BankStatement.Status.NEW),statuses(partial));
      assertTrue(partial.canConfirm());
      var finished = imports.confirm(finance,"b");
      assertEquals(partial.rows().getFirst().flowId(),finished.rows().getFirst().flowId());
      assertEquals(Collections.nCopies(2,BankStatement.Status.IMPORTED),statuses(finished));
      assertEquals(2,service.flows(finance,org,0,20).items().size());
    }
    @Test void aLateConflictingBookingProducesAnExplicitPartialReceiptAndStopsLaterRows() {
      var writer = new BankStatementImports(ledger,afterFirstWrite(() -> service.register(finance,"manual",receipt("changed","55"))),service,clock);
      writer.preview(finance,"late",input(row(2,"first","5"),row(3,"changed","8"),row(4,"later","9")));
      var partial = writer.confirm(finance,"late");
      assertEquals(BankStatement.State.PARTIAL,partial.state());
      assertFalse(partial.canConfirm());
      assertEquals(List.of(BankStatement.Status.IMPORTED,BankStatement.Status.CONFLICT,BankStatement.Status.NEW),statuses(partial));
      assertEquals("manual",partial.rows().get(1).flowId());
      assertEquals(partial,imports.confirm(finance,"late"));
      assertEquals(2,service.flows(finance,org,0,20).items().size());
    }
  }
}
