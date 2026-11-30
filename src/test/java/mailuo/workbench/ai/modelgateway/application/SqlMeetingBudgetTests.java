package mailuo.workbench.ai.modelgateway.application;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.sql.DriverManager;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import mailuo.workbench.ai.modelgateway.adapter.out.sql.*;
import mailuo.workbench.ai.modelgateway.api.*;
import mailuo.workbench.ai.modelgateway.api.ModelAccounting.*;
import mailuo.workbench.platform.directory.api.DirectoryQuery;
import mailuo.workbench.ai.modelgateway.api.MeetingBudget.Settings;
import mailuo.workbench.ai.modelgateway.api.MeetingInference.Operation;
import mailuo.workbench.ai.modelgateway.domain.*;
import mailuo.workbench.ai.modelgateway.port.out.*;
import mailuo.workbench.platform.identity.api.*;
import mailuo.workbench.platform.persistence.api.RelationalDatabase;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@EnabledIfEnvironmentVariable(named="MAILUO_SQL_PASSWORD",matches=".+")
class SqlMeetingBudgetTests {
  private final String schema = "qa_meeting_budget_" + UUID.randomUUID().toString().replace("-","");
  private final String url = System.getenv("MAILUO_SQL_URL");
  private final String user = System.getenv().getOrDefault("MAILUO_SQL_USERNAME","mailuo");
  private final String password = System.getenv("MAILUO_SQL_PASSWORD");
  private final Actor employee = new Actor("qa-person"), admin = new Actor("qa-admin",true);
  private final ModelRoute route = new ModelRoute("qa-model","QA","http://127.0.0.1:1/v1","test",null,true,0,
      BigDecimal.ONE,BigDecimal.ONE,"CNY",100);
  private RelationalDatabase db;
  private SqlModelStore store;
  private MeetingBudgets budgets;
  private ModelGateway gateway;
  private final AtomicInteger upstream = new AtomicInteger();
  private boolean fail, omitUsage;

  @BeforeEach void open() throws Exception {
    try (var c = DriverManager.getConnection(url,user,password); var q = c.createStatement()) {
      q.execute("create schema " + schema);
    }
    db = new RelationalDatabase(url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema,user,password);
    db.migrate();
    store = new SqlModelStore(db,Base64.getEncoder().encodeToString(new byte[32]));
    store.save(route);
    var access = new ResourceAccess() {
      public boolean permits(Actor a, String action, String org, String person) { return a.superAdmin() && action.equals("models.manage"); }
      public void require(Actor a, String action, String org, String person) { if (!permits(a,action,org,person)) throw new AccessDenied(); }
    };
    budgets = new MeetingBudgets(new SqlMeetingBudget(db),access);
    var json = JsonMapper.builder().build();
    var provider = new ModelProvider() {
      public List<Model> list(ModelCatalog.Provider provider,String key) { throw new AssertionError(); }
      public JsonNode complete(ModelRoute model,JsonNode payload) {
        upstream.incrementAndGet();
        if (fail) throw new IllegalStateException("upstream failure");
        var result = json.createObjectNode();
        result.putArray("choices").addObject().putObject("message").put("content","完成");
        if (!omitUsage) result.putObject("usage").put("prompt_tokens",12).put("completion_tokens",5);
        return result;
      }
    };
    var directory = (DirectoryQuery) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
        new Class<?>[]{DirectoryQuery.class}, (proxy,method,args) -> {
          if (method.getName().equals("personNames")) return Map.of(employee.employeeId(),"测试员工");
          throw new AssertionError(method);
        });
    gateway = new ModelGateway(store,directory,access,null,new ModelCatalog(List.of()),provider);
  }
  @AfterEach void close() throws Exception {
    if (db != null) db.close();
    try (var c = DriverManager.getConnection(url,user,password); var q = c.createStatement()) {
      q.execute("drop schema " + schema + " cascade");
    }
  }

  @Test void threeOperationsUseCompanyDefaultWithoutPersonalGrantAndBudgetDoesNotAffectPersonalUsage() {
    var before = budgets.read(employee);
    assertEquals(1_000_000,before.dailyLimit());
    assertEquals(80,before.warningPercent());
    assertFalse(before.canManage());
    assertThrows(AccessDenied.class,() -> budgets.update(employee,new Settings(999L,60,before.version())));
    assertEquals(ModelExecution.Block.NOT_AUTHORIZED,assertThrows(ModelExecution.Blocked.class,() -> gateway.defaultModel(employee)).reason());
    for (var op : Operation.values()) assertEquals("完成",gateway.extractMeeting(employee,op,"s","i"));
    var after = budgets.read(admin);
    assertEquals(3,after.calls());
    for (var op : Operation.values()) assertEquals(new MeetingBudget.Totals(1,12,5,0),after.byOperation().get(op));
    assertEquals(1_000_000-51,after.remainingTokens());
    assertTrue(store.usage(employee.employeeId(),1).isEmpty());
    store.allow(new ModelStore.Allowance(employee.employeeId(),route.id(),50,true));
    store.reserve(employee.employeeId(),route,50,false);
    assertEquals(1,store.usage(employee.employeeId(),1).size());
    assertEquals(3,budgets.read(admin).calls());
    store.save(new ModelRoute(route.id(),route.name(),route.baseUrl(),route.model(),null,false,1,route.inputPrice(),route.outputPrice(),route.currency(),route.maxOutput()));
    assertEquals(ModelExecution.Block.NO_DEFAULT,assertThrows(ModelExecution.Blocked.class,
        () -> gateway.extractMeeting(admin,Operation.INSIGHTS,"s","i")).reason());
    assertEquals(3,upstream.get());
  }

  @Test void simultaneousReservationSharesOneBudgetTriggersWarningAndSettlementReleasesUnusedTokens() throws Exception {
    budgets.update(admin,new Settings(1000L,70,1L));
    var requests = new ArrayList<Callable<UUID>>();
    for (int i=0; i<12; i++) requests.add(() -> {
      try { return store.reserveMeeting(employee.employeeId(),route,750,Operation.MINUTES); }
      catch (ModelExecution.Blocked denied) {
        assertTrue(denied.getMessage().contains("可用 250"));
        return null;
      }
    });
    var ids = new ArrayList<UUID>();
    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      for (var result : executor.invokeAll(requests)) { var id = result.get(); if (id != null) ids.add(id); }
    }
    assertEquals(1,ids.size());
    var held = budgets.read(admin);
    assertEquals("WARNING",held.status());
    assertEquals(750,held.heldTokens());
    assertEquals(1,held.pendingCalls());
    store.finish(ids.getFirst(),50,25,true,"SUCCEEDED",null,route);
    store.finish(ids.getFirst(),0,0,false,"UNKNOWN","REPLAY",route);
    var settled = budgets.read(admin);
    assertEquals(925,settled.remainingTokens());
    assertEquals(0,settled.pendingCalls());
    assertEquals("NORMAL",settled.status());
    assertThrows(IllegalStateException.class,() -> budgets.update(admin,new Settings(5L,70,1L)));
    assertEquals("EXHAUSTED",budgets.update(admin,new Settings(0L,75,settled.version())).status());
    assertThrows(ModelExecution.Blocked.class,() -> gateway.extractMeeting(admin,Operation.MINUTES,"s","i"));
    assertEquals(0,upstream.get());
  }

  @Test void uncertainAttemptsHoldReservationRetriesAreSeparateAndAsrReplayIsIdempotentAcrossDays() {
    fail = true;
    assertThrows(IllegalStateException.class,() -> gateway.extractMeeting(employee,Operation.AGENDA,"s","i"));
    var first = budgets.read(admin);
    assertEquals(1,first.pendingCalls());
    assertTrue(first.heldTokens() > 0);
    fail = false;
    omitUsage = true;
    gateway.extractMeeting(employee,Operation.AGENDA,"s","i");
    omitUsage = false;
    gateway.extractMeeting(employee,Operation.AGENDA,"s","i");
    var scope = UUID.randomUUID(); var chunk = UUID.randomUUID();
    budgets.recordAsr(scope,chunk,4210);
    budgets.recordAsr(scope,chunk,4210);
    var now = budgets.read(admin);
    assertEquals(3,now.calls());
    assertEquals(2,now.pendingCalls());
    assertEquals(first.heldTokens()*2,now.heldTokens());
    assertEquals(1,now.localAsrChunks());
    assertEquals(4210,now.localAsrAudioMs());
    db.transaction(c -> {
      try (var q = c.createStatement()) {
        q.executeUpdate("update model_calls set occurred_at=now()-interval '25 hours'");
        q.executeUpdate("update meeting_asr_usage set occurred_at=now()-interval '25 hours'");
      }
      return null;
    });
    budgets.recordAsr(scope,chunk,4210);
    var next = budgets.read(admin);
    assertEquals(next.dailyLimit(),next.remainingTokens());
    assertEquals(0,next.calls());
    assertEquals(0,next.localAsrChunks());
  }

  @Test void companyReportIncludesAllWorkAndPreservesShanghaiDaysUnpricedCallsAndCurrencies() {
    assertThrows(AccessDenied.class,() -> gateway.companyUsage(employee,null,null));
    var first = java.time.LocalDate.of(2026,3,1);
    assertThrows(IllegalArgumentException.class,() -> gateway.companyUsage(admin,first,first.plusDays(366)));
    var message = JsonMapper.builder().build().readTree("""
        {"model":"qa-model","messages":[{"role":"user","content":"a"}],"workType":"MEETING_MINUTES","funding":"MEETING_POOL"}
        """);
    store.allow(new ModelStore.Allowance(employee.employeeId(),route.id(),10_000,true));
    gateway.complete(employee,message); // Untrusted labels cannot reclassify the request.
    gateway.completeIntent(employee,message);
    gateway.complete(employee,message,PersonalWork.ACTION_DRAFT);
    gateway.complete(employee,message,PersonalWork.PROJECT_STAGE);
    gateway.extractMeeting(employee,Operation.AGENDA,"s","i");
    var oldCost = store.reserve("former-person",route,100,true);
    store.finish(oldCost,30,10,true,"SUCCEEDED",null,route,false);
    db.transaction(c -> {
      try (var q = c.createStatement()) {
        q.executeUpdate("update model_calls set occurred_at='2026-03-01T15:59:59Z'");
        q.executeUpdate("update model_calls set work_type=null,currency='USD',occurred_at='2026-03-01T16:00:00Z' where person_id='former-person'");
      }
      return null;
    });
    var report = gateway.companyUsage(admin,first,first.plusDays(1));
    assertEquals("Asia/Shanghai",report.timeZone());
    assertEquals(6,report.rows().size());
    var day = gateway.companyUsage(admin,first,first).rows();
    assertEquals(5,day.size());
    for (var row : day) {
      assertEquals("测试员工",row.personName()); assertEquals("CNY",row.currency());
      assertEquals(17,row.actualTokens()); assertEquals(0,row.heldTokens());
      assertEquals(0,new BigDecimal("0.000017").compareTo(new BigDecimal(row.configuredCost())));
      assertEquals("GATEWAY",row.source());
      assertEquals(row.workType().equals("MEETING_AGENDA") ? "MEETING_POOL" : "PERSONAL",row.funding());
    }
    var historical = gateway.companyUsage(admin,first.plusDays(1),first.plusDays(1)).rows().getFirst();
    assertEquals("HISTORICAL_UNCLASSIFIED",historical.workType());
    assertEquals("former-person",historical.personName());
    assertEquals("USD",historical.currency()); assertEquals(1,historical.unpricedCalls());
    assertEquals(40,historical.actualTokens()); assertEquals(0,historical.unreportedCalls());
  }

  @Test void directReservationAndReceiptAreBoundToOwnerAndObjectAndUseTheOriginalPrice() throws Exception {
    var req = new DirectRequest(UUID.randomUUID(),route.id(),1L,200L,2);
    String scope = "follow-up/qa-object";
    assertThrows(ModelExecution.Blocked.class,() -> gateway.reserveDesktopContract(employee,scope,false,req));
    store.allow(new ModelStore.Allowance(employee.employeeId(),route.id(),500,true));
    var reservations = new ArrayList<Reservation>();
    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      List<Callable<Reservation>> attempts = Collections.nCopies(5,() -> gateway.reserveDesktopContract(employee,scope,false,req));
      for (var result : executor.invokeAll(attempts)) reservations.add(result.get());
    }
    assertEquals(1,reservations.stream().filter(r -> !r.replayed()).count());
    assertEquals(1,reservations.stream().map(Reservation::callId).distinct().count());
    assertThrows(IllegalStateException.class,() -> gateway.reserveDesktopContract(employee,"draft/other",false,req));
    var call = reservations.getFirst().callId();
    var completed = new Receipt("SUCCEEDED",80L,20L,"resp-qa");
    assertThrows(AccessDenied.class,() -> gateway.acceptDesktopReceipt(admin,scope,call,completed));
    assertThrows(AccessDenied.class,() -> gateway.acceptDesktopReceipt(employee,"follow-up/other",call,completed));
    var pending = gateway.companyUsage(admin,null,null).rows().getFirst();
    assertEquals(332,pending.heldTokens()); assertEquals(1,pending.unreportedCalls());
    assertEquals(0,pending.actualTokens()); assertEquals("DESKTOP_RECEIPT",pending.source());
    store.save(new ModelRoute(route.id(),route.name(),route.baseUrl(),route.model(),null,true,1,
        BigDecimal.TEN,BigDecimal.TEN,"USD",route.maxOutput()));
    gateway.acceptDesktopReceipt(employee,scope,call,completed);
    gateway.acceptDesktopReceipt(employee,scope,call,completed);
    assertThrows(IllegalStateException.class,() -> gateway.acceptDesktopReceipt(employee,scope,call,new Receipt("UNKNOWN",null,null,null)));
    var settled = gateway.companyUsage(admin,null,null).rows().getFirst();
    assertEquals(1,settled.calls()); assertEquals(100,settled.actualTokens()); assertEquals(0,settled.heldTokens());
    assertEquals("CONTRACT",settled.workType()); assertEquals("PERSONAL",settled.funding()); assertEquals("CNY",settled.currency());
    assertEquals(0,new BigDecimal("0.0001").compareTo(new BigDecimal(settled.configuredCost())));
    assertEquals(new Reservation(call,"SUCCEEDED",true),gateway.reserveDesktopContract(employee,scope,false,req));
    assertThrows(IllegalStateException.class,() -> gateway.reserveDesktopContract(employee,scope,false,
        new DirectRequest(UUID.randomUUID(),route.id(),1L,200L,2)));
    var attempt = gateway.reserveDesktopContract(employee,scope,false,new DirectRequest(UUID.randomUUID(),route.id(),2L,1L,1));
    gateway.acceptDesktopReceipt(employee,scope,attempt.callId(),new Receipt("UNKNOWN",null,null,null));
    var unresolved = gateway.companyUsage(admin,null,null).rows().stream().filter(r -> r.currency().equals("USD")).findFirst().orElseThrow();
    assertEquals(117,unresolved.heldTokens()); assertEquals(1,unresolved.unreportedCalls()); assertEquals(0,unresolved.actualTokens());
    assertEquals(0,budgets.read(admin).calls());
  }

  @Test void olderPrecisionMigratesOnceAndTinyKnownPriceIsDistinctFromFreeAndUnpricedUsage() {
    db.transaction(c -> {
      try (var q = c.createStatement()) {
        q.execute("alter table model_calls alter column cost type numeric(20,8)");
        q.executeUpdate("""
            insert into model_calls(id,person_id,route_id,state,reserved_tokens,reported,input_tokens,output_tokens,cost,currency)
            values(gen_random_uuid(),'prior','route','SUCCEEDED',10,true,1,0,0.12345678,'CNY')
            """);
      }
      return null;
    });
    db.migrate();
    db.migrate();
    var current = new ModelRoute("qa-tiny","极小单价","http://localhost/v1","test",null,true,0,
        new BigDecimal("0.000001"),BigDecimal.ZERO,"CNY",16);
    var paid = store.reserve("tiny",current,10,true);
    store.finish(paid,1,0,true,"SUCCEEDED",null,current);
    var free = store.reserve("free",current,10,true);
    store.finish(free,0,1,true,"SUCCEEDED",null,current);
    var unknown = store.reserve("unknown",current,10,true);
    store.finish(unknown,0,1,true,"SUCCEEDED",null,current,false);
    var rows = gateway.companyUsage(admin,null,null).rows().stream().collect(java.util.stream.Collectors.toMap(Row::personId,r -> r));
    assertEquals(0,new BigDecimal("0.12345678").compareTo(new BigDecimal(rows.get("prior").configuredCost())));
    assertEquals(0,new BigDecimal("0.000000000001").compareTo(new BigDecimal(rows.get("tiny").configuredCost())));
    assertEquals(0,new BigDecimal(rows.get("free").configuredCost()).signum());
    assertEquals(0,rows.get("free").unpricedCalls());
    assertEquals(1,rows.get("unknown").unpricedCalls());
  }
}
