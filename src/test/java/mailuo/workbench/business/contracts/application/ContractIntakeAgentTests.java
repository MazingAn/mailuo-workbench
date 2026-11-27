package mailuo.workbench.business.contracts.application;

import static org.junit.jupiter.api.Assertions.*;

import com.mongodb.client.MongoClients;
import com.sun.net.httpserver.HttpServer;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import mailuo.workbench.ai.modelgateway.application.ModelGateway;
import mailuo.workbench.ai.modelgateway.domain.ModelRoute;
import mailuo.workbench.ai.modelgateway.port.out.ModelStore;
import mailuo.workbench.business.contracts.adapter.out.mongo.MongoContractAgentSessions;
import mailuo.workbench.business.contracts.adapter.out.ai.GatewayContractModel;
import mailuo.workbench.business.contracts.api.ContractIntake.*;
import mailuo.workbench.platform.identity.api.Actor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import tools.jackson.databind.json.JsonMapper;

class ContractIntakeAgentTests {
  @Test
  void recordingAcceptanceResolvesRelativePaymentsAndWarrantyEvenIfTheAcceptanceDeadlineUsesWorkdays() {
    var acceptance = new Clause("验收", "交付后15个工作日内", "第7页", null, "2022-03-15", "验收单 A-015");
    var delivery = new Clause("系统交付", "2021-12-08", "第4页");
    var warranty = new Clause("质保到期", "验收合格后6年", "第8页");
    var payment = new Clause("验收款 · 65%", "验收合格后15天内", "第5页");
    var retention = new Clause("质保金 · 5%", "验收合格满一年", "第5页");
    var schedule = ContractTimeline.calculate(new Schedule("2021-06-08", List.of(delivery, acceptance, warranty),
        List.of(payment, retention)));
    assertNull(schedule.milestones().get(1).plannedOn());
    assertEquals("2022-03-15", schedule.milestones().get(1).actualOn());
    assertEquals("验收单 A-015", schedule.milestones().get(1).actualSource());
    assertEquals("2028-03-15", schedule.milestones().getLast().plannedOn());
    assertEquals("2022-03-30", schedule.payments().getFirst().plannedOn());
    assertEquals("2023-03-15", schedule.payments().getLast().plannedOn());
    assertTrue(schedule.payments().stream().allMatch(row -> row.actualOn() == null));
  }

  @Test
  void forecastsOnlyTheDependentDatesWhenDeliveryIsExtended() {
    var delivery = new Clause("系统交付", "2026-01-31", "第4页", null, null, null, 1, null);
    var acceptance = new Clause("最终验收", "交付后10日内", "第5页");
    var warranty = new Clause("质保到期", "验收合格后一年", "第5页");
    var payment = new Clause("支付尾款", "验收合格后5天内", "第6页");
    var fixedPayment = new Clause("独立付款", "2026-03-01", "第6页");
    var result = ContractTimeline.calculate(new Schedule(null, List.of(delivery, acceptance, warranty),
        List.of(payment, fixedPayment)));
    assertEquals("2026-01-31", result.milestones().getFirst().plannedOn());
    assertEquals("2026-02-28", result.milestones().getFirst().expectedOn());
    assertEquals("2026-02-10", result.milestones().get(1).plannedOn());
    assertEquals("2026-03-10", result.milestones().get(1).expectedOn());
    assertNull(result.milestones().getLast().plannedOn());
    assertEquals("2027-03-10", result.milestones().getLast().expectedOn());
    assertEquals("2026-03-15", result.payments().getFirst().expectedOn());
    assertEquals("2026-03-01", result.payments().getLast().plannedOn());
    assertNull(result.payments().getLast().expectedOn());
    assertNull(result.milestones().get(1).actualOn());

    var recordedAcceptance = new Clause(acceptance.text(), acceptance.due(), acceptance.source(), null, "2026-02-07", "验收单");
    var withActual = ContractTimeline.calculate(new Schedule(null, List.of(delivery, recordedAcceptance, warranty), List.of(payment)));
    assertEquals("2026-02-12", withActual.payments().getFirst().plannedOn());
    assertNull(withActual.payments().getFirst().expectedOn());

    var originalDelivery = new Clause(delivery.text(), delivery.due(), delivery.source());
    var restored = ContractTimeline.calculate(new Schedule(null, List.of(originalDelivery, acceptance, warranty), List.of(payment)));
    assertNull(restored.milestones().get(1).expectedOn());
    assertNull(restored.payments().getFirst().expectedOn());
  }

  @Test
  void plansFromSignedDateOrUniqueActualAcceptanceAndLeavesWorkDaysUnresolved() {
    var acceptance = new Clause("最终验收", "自合同签署之日起30日内", "第1页", null, "2026-02-03", "第2页");
    var payment = new Clause("支付尾款", "验收合格后10日内", "第1页");
    var other = new Clause("资料移交", "签署后5个工作日内", "第1页");
    var schedule = ContractTimeline.calculate(new Schedule("2026-01-01", List.of(acceptance, other), List.of(payment)));
    assertEquals("2026-01-31", schedule.milestones().getFirst().plannedOn());
    assertEquals("2026-02-03", schedule.milestones().getFirst().actualOn());
    assertNull(schedule.milestones().getLast().plannedOn());
    assertEquals("2026-02-13", schedule.payments().getFirst().plannedOn());
    assertNull(schedule.payments().getFirst().actualOn());

    var twoStages = ContractTimeline.calculate(new Schedule("2026-01-01",
        List.of(acceptance, new Clause("初步验收", null, "第3页")), List.of(payment)));
    assertNull(twoStages.payments().getFirst().plannedOn());

    var extended = new Clause("分期交付", "签订之日起两个月内", "第5页", null, null, null, 1, "2028-01-01");
    var anchor = ContractTimeline.calculate(new Schedule("2026-01-31", List.of(extended), List.of()));
    assertEquals("2026-03-31", anchor.milestones().getFirst().plannedOn());
    assertEquals("2026-04-30", anchor.milestones().getFirst().expectedOn());
    assertNull(anchor.milestones().getFirst().actualOn());
  }

  @Test
  @EnabledIfEnvironmentVariable(named = "MAILUO_DIRECTORY_TEST_MONGO", matches = ".+")
  void globalGatewayExtractsActualEvidenceAndAnotherProcessCanContinueTheSession() throws Exception {
    var json = JsonMapper.builder().build();
    var clock = Clock.fixed(Instant.parse("2026-11-21T00:00:00Z"), ZoneOffset.UTC);
    var request = new AtomicReference<String>();
    var model = """
        {"partyA":{"name":"样本甲方研究院","source":"第1页","quote":"采购人：样本甲方研究院"},
         "workItems":[{"text":"库存管理","source":"第1页","quote":"功能清单：库存管理、出库复核。"},
                      {"text":"原件上没有的模块","source":"第1页","quote":"原件上没有的模块"}],
         "candidate":{"number":"错误编号","title":"模型重新拟写的标题","signedOn":"2026-01-01","signedSource":"第1页"},
         "content":{"summary":"三台记录仪供货与验收","amount":"128600","currency":"CNY","amountSource":"第1页",
          "technicalExcerpt":"随货交付五台打印机","technicalSource":"第1页",
          "milestones":[{"text":"最终验收","due":"签署后30日内","source":"第1页","actualOn":"2026-02-03",
            "quote":"签署后30日内完成最终验收","actualSource":"第2页","actualQuote":"2026年2月3日，设备已验收。"}],
          "payments":[{"text":"支付尾款","due":"验收合格后10日内","source":"第1页","actualOn":"2026-02-15",
            "quote":"验收合格后10日内支付尾款","actualSource":"第3页","actualQuote":"应当在2026年2月15日前支付尾款。"},
            {"text":"支付额外的运输费","source":"第1页","quote":"应另行支付运输费二万元"},
            {"text":"报销实际物流费用","due":"交货后5日内","source":"第1页","quote":"实际物流费用凭单报销"}]}}
        """;
    var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/v1/chat/completions", exchange -> {
      var body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
      request.set(body);
      var result = json.writeValueAsBytes(Map.of("choices", List.of(Map.of("finish_reason", "stop",
          "message", Map.of("content", body.contains("下一笔款什么时候核对") ? "2 月 13 日核对尾款，实际日期待确认。" : model))),
          "usage", Map.of("prompt_tokens", 400, "completion_tokens", 100)));
      exchange.sendResponseHeaders(200, result.length);
      try (var output = exchange.getResponseBody()) { output.write(result); }
    });
    server.start();
    var route = new ModelRoute("company", "公司合成测试模型", "http://127.0.0.1:" + server.getAddress().getPort() + "/v1",
        "fixture", "fixture-only-key", true, 0, BigDecimal.ZERO, BigDecimal.ZERO, "CNY", 4000);
    var gateway = new GatewayContractModel(new ModelGateway(new FixtureStore(route), null, null, "company", new mailuo.workbench.ai.modelgateway.domain.ModelCatalog(java.util.List.of()), new mailuo.workbench.ai.modelgateway.adapter.out.http.HttpModelProvider()));
    var owner = new Actor("owner");
    var id = UUID.randomUUID();
    try (var client = MongoClients.create(System.getenv("MAILUO_DIRECTORY_TEST_MONGO"))) {
      var db = client.getDatabase("mailuo_qa_contract_agent_" + UUID.randomUUID().toString().replace("-", ""));
      try {
        var source = new AgentSource(new Preview(new Content(null, null, null, List.of(),
            null, null, null, List.of(), null), List.of(), new Candidate("QA-1", "仪器采购合同", null)),
            List.of(new TextBatch("第1页", "第3页", """
            [第1页] 仪器采购合同
            [第1页] 采购人：样本甲方研究院
            [第1页] 合同编号：QA-1
            [第1页] 签署日期：2026年1月1日。合同总价人民币128600元。
            [第1页] 签署后30日内完成最终验收，验收合格后
            [第1页] 10日内支付尾款。实际物流费用凭单报销。
            [第2页] 2026年2月3日，设备已验收。
            [第3页] 应当在2026年2月15日前支付尾款。
            """)));
        var progress = new ExtractionProgress("complete", 3, 3, 0, 0, List.of(), List.of());
        var first = new ContractIntakeAgent(gateway, json, clock, new MongoContractAgentSessions(db, json, clock));
        var answer = first.start(owner, null, new ExtractionResult(id, progress, source), "重点核对验收", ignored -> {});
        assertEquals("global-model", answer.engine(), answer.toString());
        assertNull(first.sessionCustomer(owner, id));
        assertEquals(List.of("样本甲方研究院"), answer.preview().partyNames());
        assertTrue(answer.preview().evidence().stream().anyMatch(evidence -> evidence.field().equals("partyA")
            && evidence.source().equals("第1页")));
        first.associate(owner, id, "test-customer");
        assertEquals("test-customer", first.sessionCustomer(owner, id));
        assertEquals("仪器采购合同", answer.preview().candidate().title());
        assertEquals("QA-1", answer.preview().candidate().number());
        assertTrue(answer.preview().evidence().stream().anyMatch(evidence -> evidence.field().equals("signedOn")
            && evidence.source().equals("第1页") && evidence.quote().contains("签署日期")));
        assertNull(answer.preview().content().technicalExcerpt());
        assertTrue(answer.preview().notices().stream().anyMatch(notice -> notice.contains("合同标题无法与原文对应")));
        assertEquals("2026-01-31", answer.preview().content().milestones().getFirst().plannedOn());
        assertEquals("2026-02-03", answer.preview().content().milestones().getFirst().actualOn());
        assertEquals("2026-02-13", answer.preview().content().payments().getFirst().plannedOn());
        assertEquals("验收合格后10日内支付尾款", answer.preview().content().payments().getFirst().text());
        assertNull(answer.preview().content().payments().getFirst().actualOn());
        assertEquals(2, answer.preview().content().payments().size());
        assertNull(answer.preview().content().payments().getLast().due());
        assertNull(answer.preview().fulfillment());

        var reconnected = new ContractIntakeAgent(gateway, json, clock, new MongoContractAgentSessions(db, json, clock));
        assertThrows(IllegalArgumentException.class, () -> reconnected.history(new Actor("other"), id));
        reconnected.turn(owner, reconnected.context(owner, id), "再查一次尾款", ignored -> {});
        assertTrue(request.get().contains("重点核对验收"));
        assertTrue(request.get().contains("三台记录仪供货与验收"));
        assertTrue(request.get().contains("第3页"));
        assertEquals(2, reconnected.history(owner, id).turns().size());

        var plan = new mailuo.workbench.business.contracts.api.ContractFollowUp.Plan("qa", "QA-1", "设备采购", List.of(), true);
        assertTrue(reconnected.answer(owner, id, "下一笔款什么时候核对？", plan).text().contains("实际日期待确认"));
        assertEquals(3, reconnected.history(owner, id).turns().size());
        assertTrue(reconnected.followUpHistory(owner, "qa").isEmpty());
        reconnected.answer(owner, "test-customer", "下一笔款什么时候核对？", plan);
        assertEquals(1, first.followUpHistory(owner, "qa").size());
        assertTrue(first.followUpHistory(new Actor("other"), "qa").isEmpty());
        assertTrue(first.followUpHistory(owner, "qa", false).isEmpty(), "降为财务视图后不能读取原完整资料问答");
        var financePlan = new mailuo.workbench.business.contracts.api.ContractFollowUp.Plan("qa", "QA-1", "设备采购", List.of(), false);
        reconnected.answer(owner, "test-customer", "仅核对财务节点", financePlan);
        assertEquals(1, first.followUpHistory(owner, "qa", false).size());
        assertEquals(1, first.followUpHistory(owner, "qa", true).size());

        var harnessId = UUID.randomUUID();
        var harnessSource = mailuo.workbench.business.contracts.adapter.out.document.DocumentFixtures.analyzePages(Map.of(1, """
            供应链系统开发合同
            合同编号：QA-HARNESS
            签署日期：2026年1月1日
            功能清单：库存管理、出库复核。
            合同总价人民币1925000元。
            签署后30日内完成最终验收。
            验收合格后10日内支付尾款。
            """, 2, "2026年2月3日，设备已验收。", 3, "应当在2026年2月15日前支付尾款。"), List.of(), true);
        var initial = first.startLocal(owner, null, new ExtractionResult(harnessId, progress, harnessSource),
            LocalDate.parse("2026-02-04"));
        assertEquals("2026-02-04", initial.referenceOn());
        assertNull(initial.preview().content().milestones().getFirst().actualOn());
        var work = first.harnessWork(owner, harnessId);
        assertEquals("company", work.modelId());
        assertThrows(IllegalArgumentException.class, () -> first.harnessWork(new Actor("other"), harnessId));
        assertThrows(IllegalArgumentException.class, () -> first.completeHarnessBatch(owner, harnessId, 0,
            new mailuo.workbench.business.contracts.api.ContractIntake.HarnessRequest("company", "替换后的合同文字")));
        var reply = first.completeHarnessBatch(owner, harnessId, 0,
            new mailuo.workbench.business.contracts.api.ContractIntake.HarnessRequest(work.modelId(), work.batches().getFirst().text()));
        var altered = new mailuo.workbench.business.contracts.api.ContractIntake.HarnessReply(
            reply.index(), reply.modelId(), reply.modelName(), reply.text().replace("库存管理", "修改后的条目"), reply.receipt());
        assertThrows(IllegalArgumentException.class, () -> first.finishHarness(owner, harnessId,
            new mailuo.workbench.business.contracts.api.ContractIntake.HarnessResult(List.of(altered), 1)));
        var enriched = first.finishHarness(owner, harnessId,
            new mailuo.workbench.business.contracts.api.ContractIntake.HarnessResult(List.of(reply), 1));
        assertEquals("desktop-harness", enriched.engine());
        assertEquals("QA-HARNESS", enriched.preview().candidate().number());
        assertEquals("1925000", enriched.preview().content().amount());
        assertEquals("1、库存管理", enriched.preview().content().summary());
        assertEquals("2026-02-04", enriched.referenceOn());
        var acceptance = enriched.preview().content().milestones().getFirst();
        assertEquals("2026-01-31", acceptance.plannedOn());
        assertEquals("2026-02-03", acceptance.actualOn());
        assertTrue(acceptance.actualSource().startsWith("第2页"));
        var payment = enriched.preview().content().payments().getFirst();
        assertEquals("2026-02-13", payment.plannedOn());
        assertNull(payment.actualOn());
        assertTrue(request.get().contains("功能清单"));
        assertTrue(request.get().contains("workItems"));
        assertTrue(request.get().contains("2026-02-04"));

        request.set(null);
        var direct = first.directWork(owner, harnessId);
        assertEquals("fixture", direct.connection().model());
        assertEquals("fixture-only-key", direct.connection().apiKey());
        assertFalse(direct.toString().contains("fixture-only-key"));
        assertThrows(IllegalArgumentException.class, () -> first.directWork(new Actor("other"), harnessId));
        var directReply = new DirectHarnessReply(0, model, "fixture-live-revision", "provider-request-1");
        assertThrows(IllegalArgumentException.class, () -> first.finishDirect(owner, harnessId,
            new DirectHarnessResult(List.of(directReply), 1, direct.expiresAt() + 60, direct.grant())));
        var directResult = first.finishDirect(owner, harnessId,
            new DirectHarnessResult(List.of(directReply), 1, direct.expiresAt(), direct.grant()));
        assertNull(request.get(), "The Java workflow must make no provider request for a direct run");
        assertEquals("desktop-harness-direct", directResult.engine());
        assertEquals("fixture", directResult.modelName());
        assertEquals(List.of(new DirectBatchReceipt(0, "fixture-live-revision", "provider-request-1")),
            first.history(owner, harnessId).turns().getLast().result().directBatches());
        assertEquals("2026-02-13", directResult.preview().content().payments().getFirst().plannedOn());
        assertNull(directResult.preview().content().payments().getFirst().actualOn());

        var earlier = UUID.randomUUID();
        first.startLocal(owner, null, new ExtractionResult(earlier, progress, harnessSource), LocalDate.parse("2026-02-02"));
        var earlierWork = first.harnessWork(owner, earlier);
        var earlierReply = first.completeHarnessBatch(owner, earlier, 0,
            new HarnessRequest(earlierWork.modelId(), earlierWork.batches().getFirst().text()));
        var earlierResult = first.finishHarness(owner, earlier, new HarnessResult(List.of(earlierReply), 1));
        assertNull(earlierResult.preview().content().milestones().getFirst().actualOn());
        assertTrue(earlierResult.preview().notices().stream().anyMatch(notice -> notice.contains("晚于录入基准日")));

        var chinaMidnight = Clock.fixed(Instant.parse("2026-11-21T16:05:00Z"), ZoneId.of("Asia/Shanghai"));
        var chinaAgent = new ContractIntakeAgent(gateway, json, chinaMidnight, new MongoContractAgentSessions(db, json, chinaMidnight));
        var future = mailuo.workbench.business.contracts.adapter.out.document.DocumentFixtures.analyzePages(Map.of(1, "系统运维合同\n签订日期：2026-11-23\n签订后6个月内完成交付。"),
            List.of(), true);
        var unsigned = chinaAgent.startLocal(owner, null, new ExtractionResult(UUID.randomUUID(), progress, future));
        assertEquals("2026-11-22", unsigned.referenceOn());
        assertNull(unsigned.preview().candidate().signedOn());
        assertNull(unsigned.preview().content().milestones().getFirst().plannedOn());

        var local = mailuo.workbench.business.contracts.adapter.out.document.DocumentFixtures.analyzePages(Map.of(1, """
            设备供货合同
            签署日期：2026年1月1日
            第一条 签订后30日内交货。
            第二条 验收后10日内支付尾款。
            """), List.of(), true);
        var unavailable = new mailuo.workbench.business.contracts.port.out.ContractModel() {
          @Override public Route route(Actor actor) { throw new IllegalStateException("合成模型未返回可用结果"); }
          @Override public String complete(Actor actor, Route route, String system, String input) { throw new AssertionError(); }
        };
        var localAgent = new ContractIntakeAgent(unavailable, json, clock, new MongoContractAgentSessions(db, json, clock));
        var fallback = localAgent.start(owner, null, new ExtractionResult(UUID.randomUUID(),
            new ExtractionProgress("complete", 1, 1, 0, 0, List.of(), List.of()), local), "", ignored -> {});
        assertEquals("workstation-text", fallback.engine());
        assertTrue(fallback.preview().content().payments().stream()
            .anyMatch(row -> row.text().contains("尾款") && row.source().contains("第1页")));
        assertTrue(fallback.preview().content().milestones().stream()
            .anyMatch(row -> "2026-01-31".equals(row.plannedOn())));
      } finally { db.drop(); }
    } finally { server.stop(0); }
  }

  private record FixtureStore(ModelRoute route) implements ModelStore {
    @Override public List<ModelRoute> routes() { return List.of(route); }
    @Override public List<Allowance> allowances(String person) { return List.of(new Allowance(person, route.id(), 100000, true)); }
    @Override public UUID reserve(String person, ModelRoute route, long tokens, boolean admin) { return UUID.randomUUID(); }
    @Override public void finish(UUID call, long in, long out, boolean reported, String state, String error, ModelRoute route) {}
    @Override public List<Map<String, Object>> usage(String person, int days) { return List.of(); }
    @Override public void save(ModelRoute route) { throw new UnsupportedOperationException(); }
    @Override public void allow(Allowance allowance) { throw new UnsupportedOperationException(); }
  }
}

