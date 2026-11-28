package mailuo.workbench.ai.conversation.application;

import static org.junit.jupiter.api.Assertions.*;
import java.time.Clock;
import java.util.List;
import mailuo.workbench.ai.conversation.api.ResourceContext.*;
import mailuo.workbench.platform.identity.api.Actor;
import org.junit.jupiter.api.Test;

class CompoundTurnTests {
  private final Actor employee = new Actor("employee");
  private final ResourceContexts resources = new ResourceContexts(List.of(), Clock.systemUTC());
  private final FinalizeTurn verify = new FinalizeTurn(null, null, (actor, query) -> {
    String answer = query.kind() == DirectoryQuestion.Kind.COUNT ? "共五名员工。" : query.department() + "现任负责人为陈安。";
    var ref = new Ref(DirectoryQuestion.SOURCE, query.kind().name());
    return new Summary(new Label(ref, answer, "", List.of(), 1), answer);
  }, resources);

  private TurnPlanner planner(TurnIntent.Interpreter classifier) {
    return new TurnPlanner(new PrepareTurn(null), classifier, null, resources, verify);
  }
  @Test void twoIndependentLocalReadsPublishBothAuthorizedReferences() {
    var router = planner((a,p,c) -> { throw new AssertionError("deterministic pair called model"); });
    var plan = router.plan(employee, "公司有多少人？设备部谁负责？", List.of(), null, true);
    assertEquals(TurnPlanner.Strategy.LOCAL, plan.strategy());
    var result = verify.verify(employee, plan.candidate());
    assertEquals("共五名员工。\n\n设备部现任负责人为陈安。", result.text());
    assertEquals(2, result.references().size());
    // The rendering choice must not change the underlying evidence.
    var singleLine = verify.verify(employee, PrepareTurn.Candidate.batch(plan.candidate().parts(), true));
    assertFalse(singleLine.text().contains("\n"));
    assertEquals(result.references(), singleLine.references());
  }

  @Test void classifierCanDecomposeUnfamiliarWordingWithoutInventingParameters() {
    String first = "茶歇杯子按咱们公司全员一人一个该备几只";
    String second = "设备部找哪位牵头";
    var batch = new TurnIntent.Decision("facts.batch", "", List.of(
        new TurnIntent.Step(first, "employee.count", ""), new TurnIntent.Step(second, "department.manager", "设备部")));
    var router = planner((a,p,c) -> batch);
    var plan = router.plan(employee, first + "；" + second, List.of(), null, true);
    var result = verify.verify(employee, plan.candidate());
    assertEquals(2, result.references().size());
    assertTrue(result.text().contains("设备部"));
    var incomplete = router.plan(employee, "调整条件以后" + first + "；" + second, List.of(), null, true);
    assertTrue(incomplete.candidate().parts().isEmpty());
    assertTrue(verify.verify(employee, incomplete.candidate()).references().isEmpty());
  }

  @Test void explicitlyNamedHomeDepartmentsKeepTheirOwnScopeThroughAReportingPreamble() {
    String question = "周会要报两个部门的人手：主归属质量验证部的现在有几人";
    var query = DirectoryQuestion.parse(question);
    assertNotNull(query);
    assertEquals("质量验证部",query.department());
    assertEquals("市场部", DirectoryQuestion.parse("请按主归属告诉我市场部有多少人。").department());
    assertEquals("研发中心",DirectoryRequestScope.forStatistics("另外，主要归属部门为研发中心的有几位？","").department());
    assertEquals(DirectoryRequestScope.Area.UNSUPPORTED, DirectoryRequestScope.forStatistics("去年主归属设备部的人有几位？","设备部").area());
  }

  @Test void sharedRosterClarificationAndQuotedWritesAreNotSplit() {
    assertTrue(TurnClauses.independent("查客户最近合同的签订日期，合同名称和金额分别是多少？").isEmpty());
    assertTrue(TurnClauses.independent("我们公司有多少人？这里说的只限质量验证部，其他部门先别算。").isEmpty());
    assertTrue(TurnClauses.independent("请把“公司有多少人，市场部谁负责”翻译成英语").isEmpty());
    assertTrue(TurnClauses.independent("如果公司有多少人还没确定，先把市场部负责人改成张三。").isEmpty());
    assertTrue(TurnClauses.independent("我们公司有多少人，分别是谁？").isEmpty());
  }

  @Test void producingTextCanNeverBecomeAVisitOrAPaymentReceipt() {
    var router = planner((a,p,c) -> { throw new AssertionError("explicit composition should skip the classifier"); });
    var plan = router.plan(employee, "先别给对方发消息，只替我拟一条提醒付款的短信；收没收到钱这件事尚未核实。", List.of(), null, true);
    assertEquals(TurnIntent.Capability.GENERAL, plan.capability());
    assertEquals(TurnPlanner.Mode.HARNESS, plan.mode());
    assertFalse(TurnPlanner.draftOnly("给我写一封催款邮件并发送给对方"));
    assertEquals(List.of("把两项数字放一行：公司一共多少位在职", "青篱迁站完成了百分之多少？"),
        TurnClauses.independent("把两项数字放一行：公司一共多少位在职，另外青篱迁站完成了百分之多少？"));
    assertEquals(DirectoryRequestScope.Area.COMPANY,
        DirectoryRequestScope.forStatistics("两项数字放一行：这会儿公司一共多少位在职", "").area());
  }

  @Test void authorizationIsCheckedForEachItemAtPublication() {
    var local = planner((a,p,c) -> { throw new AssertionError(); });
    var plan = local.plan(employee, "公司有多少人？设备部谁负责？", List.of(), null, true);
    var restricted = new FinalizeTurn(null, null, (actor,query) -> {
      if (query.kind() == DirectoryQuestion.Kind.MANAGER)
        throw new mailuo.workbench.platform.identity.api.AccessDenied();
      return new Summary(new Label(new Ref(DirectoryQuestion.SOURCE, "count"), "人数", "", List.of(), 0), "共五名员工。");
    }, resources);
    var result = restricted.verify(employee, plan.candidate());
    assertEquals(1, result.references().size());
    assertTrue(result.text().contains("没有查看"));
    assertFalse(result.text().contains("陈安"));
  }
}
