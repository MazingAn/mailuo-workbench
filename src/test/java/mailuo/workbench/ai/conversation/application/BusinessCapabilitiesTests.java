package mailuo.workbench.ai.conversation.application;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import mailuo.workbench.ai.conversation.api.ResourceContext.Ref;
import mailuo.workbench.ai.conversation.application.BusinessCapabilities.*;
import mailuo.workbench.platform.identity.api.AccessDenied;
import mailuo.workbench.platform.identity.api.Actor;
import org.junit.jupiter.api.Test;

class BusinessCapabilitiesTests {
  private final TurnIntent.Context fresh = new TurnIntent.Context(null,null,List.of());
  private static Definition menu(String id,String name) {
    return new Definition(id,"审批","读取当前员工提交的待审业务",false,List.of(),List.of(),Mode.READ,List.of(name));
  }
  private static Registration register(Definition definition) {
    return new Registration(definition,request -> Result.read("当前员工的结果",List.of(new Ref("APPROVAL","own"))));
  }

  @Test void registerOnceAndOpenOnlyAnExactUnqualifiedReadMenu() {
    var submitted = register(menu("approval.own","我的申请"));
    var catalog = new BusinessCapabilities(List.of(() -> List.of(submitted)));
    for (String text : List.of("我的申请","请帮我打开我的申请。","看看 我的申请？","我有哪些申请？","请问我的申请都有哪些呢？",
        "我目前还有哪几项申请"))
      assertEquals(submitted,catalog.direct(text).orElseThrow());
    for (String text : List.of("删除我的申请","看看我去年的申请","看看我的申请，再发给周工","打开我的申请里的金额","其他人的申请",
        "他有哪些申请","我有哪些本周到期的申请","我有哪些申请需要转交","我有哪些申请和待办","复述“我有哪些申请”","如果我有申请呢"))
      assertTrue(catalog.direct(text).isEmpty());
    var ambiguous = new BusinessCapabilities(List.of(() -> List.of(submitted,register(menu("another.read","我的申请")))));
    assertTrue(ambiguous.direct("我的申请").isEmpty());
    assertTrue(ambiguous.direct("我有哪些申请").isEmpty());
    assertThrows(IllegalArgumentException.class,() -> new BusinessCapabilities(List.of(() -> List.of(submitted,submitted))));
    assertThrows(IllegalArgumentException.class,() -> new BusinessCapabilities(List.of(() -> List.of(register(menu("employee.count","测试"))))));
  }

  @Test void retrievalUsesFieldAndReferenceMetadataAndBroadensForUnfamiliarLanguage() {
    var records = register(new Definition("lab.trace","实验室","读取仪器维护报告",true,
        List.of("质谱编号","校准日期"),List.of("INSTRUMENT"),Mode.READ));
    var unrelated = register(new Definition("orchard.trace","果园","展示果树栽植资料",false,List.of(),List.of(),Mode.READ));
    var catalog = new BusinessCapabilities(List.of(() -> List.of(records,unrelated)));
    var matches = catalog.retrieve("质谱编号对应的校准日期",new TurnIntent.Context(null,null,List.of("INSTRUMENT")));
    assertFalse(matches.expanded()); assertEquals(records.definition(),matches.definitions().getFirst());
    assertTrue(matches.find(unrelated.definition().id()).isEmpty());
    var planning=catalog.planningCandidates("质谱编号对应的校准日期",new TurnIntent.Context(null,null,List.of("INSTRUMENT")));
    assertEquals(matches.definitions(),planning.definitions().subList(0,planning.detailedCount()));
    assertTrue(planning.definitions().subList(planning.detailedCount(),planning.definitions().size()).contains(unrelated.definition()));
    var review=catalog.availabilityReview();
    assertTrue(review.find("orchard.trace").isPresent());
    assertTrue(review.find("action.project_note").isPresent());
    assertTrue(review.find("conversation.general").isEmpty());
    assertEquals(catalog.all().definitions().stream().filter(d->d.mode()!=Mode.CONTROL).count(),
        review.definitions().stream().filter(d->d.mode()!=Mode.CONTROL).count());
    var weak = catalog.retrieve("那边如何了",fresh);
    assertTrue(weak.expanded());
    assertEquals(catalog.all().definitions().size(),weak.definitions().size());
  }

  @Test void registrationDelegatesToTheOwningServiceOnlyWithAdmissibleInputs() {
    var calls = new AtomicInteger();
    var registration = new Registration(menu("approval.own","我的申请"),request -> {
      calls.incrementAndGet(); assertEquals("reader",request.actor().employeeId()); throw new AccessDenied();
    });
    var actor = new Actor("reader");
    assertEquals(Status.NEEDS_INPUT,registration.prepare(new Request(actor,"待审", "另一员工",List.of())).status());
    assertEquals(Status.NEEDS_INPUT,registration.prepare(new Request(actor,"待审", "",List.of(new Ref("CONTRACT","other")))).status());
    assertEquals(0,calls.get());
    assertEquals(Status.DENIED,registration.prepare(new Request(actor,"待审","",List.of())).status());
    assertEquals(1,calls.get());
    var confirmation = new Registration(new Definition("approval.prepare","审批","准备核对草稿",false,List.of(),List.of(),Mode.CONFIRM),
        request -> Result.read("办理已完成",List.of()));
    assertThrows(IllegalStateException.class,() -> confirmation.prepare(new Request(actor,"办理","",List.of())));
  }
}
