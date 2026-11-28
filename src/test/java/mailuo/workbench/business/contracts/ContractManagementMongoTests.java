package mailuo.workbench.business.contracts;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import com.mongodb.ConnectionString;
import com.mongodb.client.MongoClients;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.SequenceInputStream;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.HashMap;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import jakarta.servlet.ServletInputStream;
import mailuo.workbench.bootstrap.http.ContractIntakeController;
import mailuo.workbench.bootstrap.ops.WorkstationDirectoryWriter;
import mailuo.workbench.business.contracts.adapter.out.mongo.MongoContractRegister;
import mailuo.workbench.business.contracts.api.ContractFile.*;
import mailuo.workbench.business.contracts.api.*;
import mailuo.workbench.business.contracts.application.ContractManagement;
import mailuo.workbench.business.contracts.application.ContractFulfillment;
import mailuo.workbench.business.contracts.application.ContractIntakeService;
import mailuo.workbench.business.crm.api.*;
import mailuo.workbench.platform.approval.adapter.out.mongo.MongoApprovalStore;
import mailuo.workbench.platform.approval.application.ResourceReviewService;
import mailuo.workbench.business.crm.api.CustomerCard;
import mailuo.workbench.platform.evidence.adapter.out.fs.FileOriginalStore;
import mailuo.workbench.platform.identity.api.*;
import mailuo.workbench.platform.identity.api.AccessDenied;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.DelegatingServletInputStream;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.json.JsonMapper;

@EnabledIfEnvironmentVariable(named="MAILUO_DIRECTORY_TEST_MONGO",matches=".+")
class ContractManagementMongoTests {
  private static void assertProjection(Item expected, mailuo.workbench.business.crm.api.CustomerContracts.ContractView actual) {
    var mapper = JsonMapper.builder().build();
    assertEquals(mapper.valueToTree(expected), mapper.valueToTree(actual));
  }

  @TempDir Path originals;

  @Test void legacyRegistrationBecomesReviewedVersionAndRevocationTakesEffect() throws Exception {
    var sales = new Actor("sales");
    var reviewer = new Actor("reviewer");
    var finance = new Actor("finance");
    var engineer = new Actor("engineer");
    var outsider = new Actor("outsider");
    var both = Set.of(ContentLabel.FINANCE,ContentLabel.TECHNICAL);
    var labels = new HashMap<Actor,Set<ContentLabel>>();
    labels.put(sales,both); labels.put(reviewer,both); labels.put(finance,Set.of(ContentLabel.FINANCE));
    labels.put(engineer,Set.of(ContentLabel.TECHNICAL)); labels.put(outsider,both);
    var access = new ResourceAccess() {
      public boolean permits(Actor actor,String action,String org,String person) {
        if (!"business".equals(org) || outsider.equals(actor)) return false;
        return switch(action) {
          case "contracts.manage" -> sales.equals(actor);
          case "approvals.review", "contracts.original.read" -> reviewer.equals(actor) || sales.equals(actor);
          case "contracts.finance.read" -> finance.equals(actor);
          case "contracts.technical.read" -> engineer.equals(actor);
          default -> false;
        };
      }
      public void require(Actor actor,String action,String org,String person) {
        if (!permits(actor,action,org,person)) throw new AccessDenied();
      }
    };
    var positions = new CrmPositionAccess() {
      public Set<String> readableOrganizations(Actor actor) { return sales.equals(actor) ? Set.of("business") : Set.of(); }
      public boolean canRead(Actor actor,String org) { return readableOrganizations(actor).contains(org); }
      public boolean canMaintain(Actor actor,String org) { return canRead(actor,org); }
      public void requireMaintain(Actor actor,String org) { if (!canMaintain(actor,org)) throw new AccessDenied(); }
    };
    CustomerDirectory customers = (actor,id) -> {
      if (!sales.equals(actor)) throw new CustomerDirectory.Missing();
      return new CustomerCard(id,"客户","business",null,null,null,null,null,true,1);
    };
    try (var client = MongoClients.create(System.getenv("MAILUO_DIRECTORY_TEST_MONGO"))) {
      var db = client.getDatabase("mailuo_qa_contract_"+UUID.randomUUID().toString().replace("-",""));
      try {
        var store = new MongoContractRegister(db);
        var approvalStore = new MongoApprovalStore(db,JsonMapper.builder().build());
        approvalStore.initializeIndexes();
        var contracts = new ContractManagement(store,customers,positions,access,
            (actor,required) -> labels.getOrDefault(actor,Set.of()).containsAll(required),new FileOriginalStore(originals),
            new ContractReviews(new ResourceReviewService(approvalStore,Clock.systemUTC())));
        store.register(new ContractRecord("C","NO-1","样本","client",1));
        assertEquals(List.of("C"), contracts.exactNames(sales,List.of("no-1"),8).stream().map(Item::id).toList());
        assertTrue(contracts.exactNames(outsider,List.of("样本"),8).isEmpty());
        assertProjection(contracts.item(sales, "C"), contracts.forCustomer(sales, "client", true).getFirst().contract());
        assertTrue(contracts.forCustomer(engineer, "client", false).isEmpty());
        assertThrows(CustomerDirectory.Missing.class, () -> contracts.forCustomer(engineer, "client", true));
        assertEquals(0,contracts.list(sales,0,1,false).getFirst().revision());
        assertTrue(contracts.list(engineer,0,1,false).isEmpty());
        assertNull(contracts.item(sales,"C").signedOn());
        var bytes = "签署日期 2026-11-12；价款 100.25；技术响应 2 秒".getBytes(StandardCharsets.UTF_8);
        contracts.upload(sales,"C",0,"样本.txt",new ByteArrayInputStream(bytes));
        assertThrows(IllegalArgumentException.class, () -> new Fields(1,BigDecimal.ONE,"CNY","价款","响应","第三条","2026-02-30"));
        var fields = new Fields(1,new BigDecimal("100.25"),"CNY","第二条 价款","响应 2 秒","第三条 技术","2026-11-12");
        contracts.save(sales,"C",fields);
        assertThrows(IllegalStateException.class, () -> contracts.save(sales,"C",fields));
        assertThrows(IllegalArgumentException.class, () -> contracts.submit(sales,new Submission("C",2,false),null));
        assertThrows(AccessDenied.class, () -> contracts.submit(sales,new Submission("C",2,true),"other"));
        store.freeze(store.state("C").orElseThrow(),sales.employeeId());
        // 模拟旧版已冻结、归档但尚未关联审批的合同，部门须从可见客户解析。
        db.getCollection("contract_register").updateOne(com.mongodb.client.model.Filters.eq("_id","C"),
            com.mongodb.client.model.Updates.unset("organizationId"));
        store.archive(store.state("C").orElseThrow());
        var revisionTwo = new Submission("C",2,true);
        assertThrows(IllegalStateException.class, () -> contracts.committedSubmission(sales,revisionTwo));
        assertNull(store.state("C").orElseThrow().approvalId());
        var initialReceipt = contracts.submitForWorkflow(sales,revisionTwo);
        assertEquals("business",store.state("C").orElseThrow().organizationId());
        var pending = contracts.list(reviewer,0,1,true).getFirst();
        assertTrue(pending.canReview());
        assertProjection(pending, contracts.forCustomer(reviewer, "client", false).getFirst().contract());
        assertEquals("PENDING",contracts.submit(sales,new Submission("C",2,true),null).status());
        assertThrows(AccessDenied.class, () -> contracts.decide(sales,"C",new Decision(2,true,true,"ok")));
        assertTrue(contracts.list(finance,0,1,false).isEmpty());
        contracts.decide(reviewer,"C",new Decision(2,false,true,"核对来源"));
        assertEquals("RETURNED",contracts.submit(sales,revisionTwo,null).status());
        assertEquals(initialReceipt,contracts.submitForWorkflow(sales,revisionTwo));
        assertEquals("核对来源",contracts.draft(sales,"C").reason());
        contracts.save(sales,"C",new Fields(2,fields.amount(),"CNY","第二条 价款",fields.technicalExcerpt(),fields.technicalSource()));
        contracts.submit(sales,new Submission("C",3,true),null);
        assertThrows(IllegalStateException.class, () -> contracts.decide(reviewer,"C",new Decision(2,true,true,"ok")));
        contracts.decide(reviewer,"C",new Decision(3,true,true,"核对通过"));
        assertEquals("100.25",contracts.finance(finance,"C").amount());
        assertEquals("响应 2 秒",contracts.technical(engineer,"C").technicalExcerpt());
        assertProjection(contracts.item(engineer, "C"), contracts.forCustomer(engineer, "client", false).getFirst().contract());
        assertFalse(contracts.forCustomer(engineer, "client", false).getFirst().contract().canFinance());
        assertTrue(contracts.forCustomer(engineer, "other-client", false).isEmpty());
        assertEquals("APPROVED",contracts.list(engineer,0,1,false).getFirst().status());
        assertEquals("2026-11-12",contracts.list(engineer,0,1,false).getFirst().signedOn());
        assertThrows(AccessDenied.class, () -> contracts.finance(engineer,"C"));
        assertThrows(AccessDenied.class, () -> contracts.open(finance,"C",3));
        assertThrows(AccessDenied.class, () -> contracts.draft(engineer,"C"));
        assertThrows(ContractManagement.Missing.class, () -> contracts.technical(outsider,"C"));
        try (var stream = contracts.open(sales,"C",3).stream()) { assertArrayEquals(bytes,stream.readAllBytes()); }
        contracts.save(sales,"C",new Fields(3,new BigDecimal("999"),"USD","另页","新增内容","新出处",""));
        assertNull(contracts.item(sales,"C").signedOn());
        assertEquals("2026-11-12",contracts.item(finance,"C").signedOn());
        assertEquals("100.25",contracts.finance(finance,"C").amount());
        assertEquals(3,contracts.list(engineer,0,1,false).getFirst().revision());
        assertEquals(2,db.getCollection("contract_review_materials").countDocuments());
        assertEquals(initialReceipt,contracts.committedSubmission(sales,revisionTwo));
        assertEquals(initialReceipt,contracts.submitForWorkflow(sales,revisionTwo));
        assertThrows(IllegalStateException.class, () -> contracts.submit(sales,revisionTwo,null));
        assertThrows(IllegalArgumentException.class, () -> contracts.committedSubmission(sales,new Submission("C",2,false)));
        assertThrows(IllegalStateException.class, () -> contracts.committedSubmission(sales,new Submission("C",1,true)));

        var fulfillment = new ContractFulfillment(contracts, store, Clock.systemUTC());
        assertEquals(ContractLifecycle.Status.UNRECORDED, fulfillment.read(sales, "C").state().status());
        var inProgress = new ContractLifecycle.Update(0L, ContractLifecycle.Status.IN_PROGRESS, "2026-11-13", null);
        var firstStatus = fulfillment.update(sales, "C", inProgress);
        assertEquals(firstStatus, fulfillment.update(sales, "C", inProgress));
        assertThrows(IllegalStateException.class, () -> fulfillment.update(sales, "C",
            new ContractLifecycle.Update(0L, ContractLifecycle.Status.COMPLETED, "2026-11-20", "验收完成")));
        assertEquals(ContractLifecycle.Status.IN_PROGRESS, contracts.item(finance, "C").fulfillmentStatus());
        assertFalse(contracts.item(finance, "C").canMaintainFulfillment());
        assertThrows(ContractManagement.Missing.class, () -> fulfillment.read(finance, "C"));
        assertThrows(ContractManagement.Missing.class, () -> fulfillment.update(finance, "C",
            new ContractLifecycle.Update(1L, ContractLifecycle.Status.COMPLETED, null, "验收完成")));
        var completed = fulfillment.update(sales, "C",
            new ContractLifecycle.Update(1L, ContractLifecycle.Status.COMPLETED, "2026-11-20", "验收完成"));
        assertTrue(completed.nextStatuses().isEmpty());
        assertEquals(2, completed.state().history().size());
        assertEquals("DRAFT", contracts.item(sales, "C").status());
        assertEquals("100.25", contracts.finance(finance, "C").amount());

        var intake = new ContractIntakeService(contracts, store, new FileOriginalStore(originals), Clock.systemUTC(), new mailuo.workbench.business.contracts.adapter.out.document.LocalContractDocuments(contracts, Clock.systemUTC(), null, null, null));
        var sampled = "技术服务合同\n合同编号：QA-A\n第一条 服务内容为验收。".getBytes(StandardCharsets.UTF_8);
        var agentSource = intake.agentSource(sales, new ContractIntake.Source("client", "AI样本.txt", sampled));
        assertEquals("QA-A", agentSource.preview().candidate().number());
        assertTrue(store.find("A").isEmpty());
        assertThrows(IllegalArgumentException.class, () -> intake.record(sales,
            new ContractIntake.Registration("A", "QA-A", "技术服务合同", "client", "AI样本.txt", sampled,
                agentSource.preview().content(), false)));
        assertTrue(store.find("A").isEmpty());
        var confirmed = intake.record(sales, new ContractIntake.Registration("A", "QA-A", "技术服务合同", "client",
            "AI样本.txt", sampled, agentSource.preview().content(), true));
        assertEquals("QA-A", store.find(confirmed.id()).orElseThrow().number());
        var historical = new ContractIntake.Registration("H", "NO-H", "已完结合同", "client", null, null,
            null, true, new ContractLifecycle.Initial("2022-04-20", ContractLifecycle.Status.COMPLETED,
                "2022-08-20", "历史验收记录"));
        assertEquals(intake.record(sales, historical), intake.record(sales, historical));
        assertEquals("2022-04-20", contracts.item(sales, "H").signedOn());
        assertNull(contracts.draft(sales, "H").filename());
        assertEquals(ContractLifecycle.Status.COMPLETED, new MongoContractRegister(db).state("H").orElseThrow().lifecycle().status());
        assertEquals(2, contracts.list(sales, 0, 10, false, ContractLifecycle.Status.COMPLETED).size());
        assertEquals(0, contracts.list(sales, 0, 10, false, ContractLifecycle.Status.UNRECORDED).size());

        var fresh = intake.record(sales, new ContractIntake.Registration("N", "NO-N", "新签合同", "client", null, null,
            null, true));
        assertEquals(ContractLifecycle.Status.PENDING, fulfillment.read(sales, fresh.id()).state().status());

        var unverified = new ContractIntake.Registration("U", "NO-U", "履约待核实", "client", null, null,
            null, true, new ContractLifecycle.Initial("2025-01-20", ContractLifecycle.Status.UNRECORDED, null, null));
        var unknown = intake.record(sales, unverified);
        assertEquals(unknown, intake.record(sales, unverified));
        assertEquals(ContractLifecycle.Status.UNRECORDED, fulfillment.read(sales, unknown.id()).state().status());
        assertEquals(unknown.id(), contracts.ledger(sales, 0, 10, ContractLifecycle.Status.UNRECORDED).getFirst().id());
        assertEquals(ContractLifecycle.Status.IN_PROGRESS, fulfillment.update(sales, unknown.id(),
            new ContractLifecycle.Update(1L, ContractLifecycle.Status.IN_PROGRESS, null, null)).state().status());

        var json = JsonMapper.builder().build();
        var drafts = new mailuo.workbench.business.contracts.application.ContractIntakeDrafts(intake,
            new FileOriginalStore(originals), new mailuo.workbench.business.contracts.adapter.out.mongo.MongoContractIntakeDrafts(db, json));
        var uploaded = drafts.upload(sales, new mailuo.workbench.business.contracts.application.ContractIntakeDrafts.Upload("草稿样本.txt"),
            new java.io.ByteArrayInputStream(sampled));
        assertTrue(store.find(uploaded.id().toString()).isEmpty());
        var saved = drafts.save(sales, uploaded.id(), new mailuo.workbench.business.contracts.application.ContractIntakeDrafts.Save(0,
            json.readTree("""
                {"review":{"title":"人工填写的标题","content":{"amount":"尚未核对"}}}
                """)));
        assertEquals(1, saved.version());
        var reopened = new mailuo.workbench.business.contracts.application.ContractIntakeDrafts(intake,
            new FileOriginalStore(originals), new mailuo.workbench.business.contracts.adapter.out.mongo.MongoContractIntakeDrafts(db, json));
        assertEquals("人工填写的标题", reopened.get(sales, uploaded.id()).fields().at("/review/title").asText());
        assertFalse(reopened.recent(sales).isEmpty());
        var workingOriginal = reopened.openOriginal(sales, uploaded.id());
        assertEquals("草稿样本.txt", workingOriginal.filename());
        try (var stream = workingOriginal.stream()) {
          org.junit.jupiter.api.Assertions.assertArrayEquals(sampled, stream.readAllBytes());
        }
        assertThrows(RuntimeException.class, () -> reopened.openOriginal(finance, uploaded.id()));
        assertEquals("QA-A", reopened.read(sales, uploaded.id(), ignored -> {}).source().preview().candidate().number());
        var entry = new mailuo.workbench.business.contracts.application.ContractIntakeDrafts.Register(
            saved.version(), "", true, "人工填写的标题", "client", "示例买方", "示例服务方", "B", null, null);
        var registered = reopened.register(sales, uploaded.id(), entry);
        assertEquals(registered, reopened.register(sales, uploaded.id(), entry));
        assertEquals(ContractLifecycle.Status.UNRECORDED, fulfillment.read(sales, registered.id()).state().status());
        assertEquals("示例买方", contracts.draft(sales, registered.id()).intake().partyA());
        assertNull(contracts.draft(sales, registered.id()).intake().summary());
        assertThrows(IllegalStateException.class, () -> reopened.openOriginal(sales, uploaded.id()));
        try (var stream = contracts.open(sales, registered.id(), 1).stream()) {
          org.junit.jupiter.api.Assertions.assertArrayEquals(sampled, stream.readAllBytes());
        }
        assertTrue(reopened.recent(sales).isEmpty());
        var conversation = reopened.recent(sales, true, 0).getFirst();
        assertEquals(uploaded.id(), conversation.id());
        assertTrue(conversation.registered());
        assertTrue(reopened.recent(sales, true, 1).isEmpty());

        // Both presentations retain one work item; attaching an original and registering keep its ID.
        assertEquals(uploaded.id().toString(), registered.id());
        assertEquals("人工填写的标题", reopened.get(sales, uploaded.id()).fields().at("/review/title").asText());
        var manual = reopened.create(sales);
        assertFalse(manual.hasOriginal());
        assertThrows(IllegalStateException.class, () -> reopened.openOriginal(sales, manual.id()));
        var manualFields = json.readTree("{\"review\":{\"title\":\"两种界面共同草稿\"}}");
        var manualSaved = reopened.save(sales, manual.id(), new mailuo.workbench.business.contracts.application.ContractIntakeDrafts.Save(0, manualFields));
        assertThrows(RuntimeException.class, () -> reopened.get(outsider, manual.id()));
        assertThrows(IllegalStateException.class, () -> reopened.save(sales, manual.id(), new mailuo.workbench.business.contracts.application.ContractIntakeDrafts.Save(0, manualFields)));
        var attachment = new mailuo.workbench.business.contracts.application.ContractIntakeDrafts.Attach(manualSaved.version(), "补充的原件.txt");
        var attached = reopened.attachOriginal(sales, manual.id(), attachment, new java.io.ByteArrayInputStream(sampled));
        assertEquals(manual.id(), attached.id());
        assertTrue(attached.hasOriginal());
        assertEquals("两种界面共同草稿", attached.fields().at("/review/title").asText());
        assertThrows(IllegalStateException.class, () -> reopened.attachOriginal(sales, manual.id(), attachment, new java.io.ByteArrayInputStream(sampled)));
        var attachedEntry = new mailuo.workbench.business.contracts.application.ContractIntakeDrafts.Register(attached.version(), "MODE-SAME", false,
            "两种界面共同草稿", "client", "示例买方", "示例服务方", "B", null, null);
        var sameRecord = reopened.register(sales, manual.id(), attachedEntry);
        assertEquals(manual.id().toString(), sameRecord.id());
        assertEquals(sameRecord, reopened.register(sales, manual.id(), attachedEntry));
        assertEquals("两种界面共同草稿", reopened.get(sales, manual.id()).fields().at("/review/title").asText());

        verifyLargeScan(sales, intake, store, db.getName());

        labels.put(sales,Set.of());
        assertThrows(ContractManagement.Missing.class, () -> contracts.committedSubmission(sales,revisionTwo));
        assertThrows(ContractManagement.Missing.class, () -> contracts.submitForWorkflow(sales,revisionTwo));
        assertEquals(java.util.List.of("business"), contracts.context(sales).managedOrganizations());
        assertTrue(contracts.context(sales).materialOrganizations().isEmpty());
        assertTrue(contracts.context(finance).managedOrganizations().isEmpty());
        assertEquals("100.25", contracts.finance(finance, "C").amount());
        assertEquals("C", contracts.ledger(finance, 0, 10, ContractLifecycle.Status.COMPLETED).getFirst().id());
        var limitedRow = contracts.ledger(sales, 0, 10, ContractLifecycle.Status.COMPLETED).getFirst();
        assertEquals("RESTRICTED", limitedRow.status());
        assertTrue(limitedRow.canMaintainFulfillment());
        assertFalse(limitedRow.canViewDraft());
        assertThrows(ContractManagement.Missing.class, () -> contracts.draft(sales, "C"));
        assertNull(fulfillment.read(sales, "H").state().history().getFirst().note());

        var basicWork = reopened.create(sales);
        assertFalse(basicWork.hasOriginal());
        var basicFields = json.readTree("{\"review\":{\"title\":\"仅基本登记\",\"content\":{}}}");
        var basicSaved = reopened.save(sales, basicWork.id(), new mailuo.workbench.business.contracts.application.ContractIntakeDrafts.Save(0, basicFields));
        assertThrows(RuntimeException.class, () -> reopened.attachOriginal(sales, basicWork.id(),
            new mailuo.workbench.business.contracts.application.ContractIntakeDrafts.Attach(basicSaved.version(), "无权上传.txt"), new java.io.ByteArrayInputStream(sampled)));
        assertThrows(RuntimeException.class, () -> reopened.save(sales, basicWork.id(), new mailuo.workbench.business.contracts.application.ContractIntakeDrafts.Save(basicSaved.version(),
            json.readTree("{\"review\":{\"content\":{\"amount\":\"100\"}}}"))));
        var basicEntry = new mailuo.workbench.business.contracts.application.ContractIntakeDrafts.Register(basicSaved.version(), "MODE-BASIC", false,
            "仅基本登记", "client", "示例买方", "示例服务方", "B", null, null);
        assertEquals(basicWork.id().toString(), reopened.register(sales, basicWork.id(), basicEntry).id());
        assertEquals(basicWork.id().toString(), reopened.register(sales, basicWork.id(), basicEntry).id());

        var basic = intake.record(sales, new ContractIntake.Registration("B", "NO-B", "基本登记", "client",
            null, null, null, true, new ContractLifecycle.Initial("2025-11-15", ContractLifecycle.Status.IN_PROGRESS,
                null, null)));
        var basicState = fulfillment.update(sales, basic.id(),
            new ContractLifecycle.Update(1L, ContractLifecycle.Status.COMPLETED, "2025-11-20", "验收单 25-01"));
        assertEquals("验收单 25-01", basicState.state().history().getLast().note());
        assertTrue(contracts.ledger(sales, 0, 10, ContractLifecycle.Status.COMPLETED).stream()
            .anyMatch(item -> item.id().equals(basic.id()) && "2025-11-15".equals(item.signedOn())));
        assertThrows(AccessDenied.class, () -> intake.preview(sales, new ContractIntake.Source("client", "原件.txt", bytes)));
        assertThrows(AccessDenied.class, () -> intake.agentSource(sales, new ContractIntake.Source("client", "原件.txt", bytes)));
        assertThrows(AccessDenied.class, () -> intake.record(sales, new ContractIntake.Registration("X", "NO-X",
            "材料权限验证", "client", null, null,
            new ContractIntake.Content(null, "限制内容", null, null, null, null, null, null, null),
            true)));
        assertTrue(store.find("X").isEmpty());
        labels.put(engineer,Set.of());
        assertTrue(contracts.list(engineer,0,1,false).isEmpty());
        assertTrue(contracts.forCustomer(engineer, "client", false).isEmpty());
        assertThrows(ContractManagement.Missing.class, () -> contracts.technical(engineer,"C"));
      } finally { db.drop(); }
    }
  }

  private void verifyLargeScan(Actor sales, ContractIntakeService intake, MongoContractRegister store,
      String database) throws Exception {
    Path scan = originals.resolve("scan.pdf");
    try (var pdf = new PDDocument()) {
      var page = new PDPage();
      pdf.addPage(page);
      var pixels = new BufferedImage(3072, 2048, BufferedImage.TYPE_3BYTE_BGR);
      new Random(42).nextBytes(((DataBufferByte) pixels.getRaster().getDataBuffer()).getData());
      var image = LosslessFactory.createFromImage(pdf, pixels);
      try (var content = new PDPageContentStream(pdf, page)) { content.drawImage(image, 0, 0, 600, 400); }
      pdf.save(scan.toFile());
    }
    assertTrue(Files.size(scan) > ContractIntake.MAX_LEGACY_JSON_BYTES);
    var json = JsonMapper.builder().build();
    var writer = new WorkstationDirectoryWriter(new ConnectionString("mongodb://localhost/" + database));
    var controller = new ContractIntakeController(intake, token -> sales, writer, json);
    verifyAsyncStream(controller, json);
    var details = json.writeValueAsBytes(new ContractIntake.Source("client", "扫描合同.pdf", null));
    try (var file = Files.newInputStream(scan)) {
      var preview = controller.agentSourceFile(binaryRequest(details, file));
      assertTrue(preview.batches().isEmpty());
      assertTrue(preview.preview().notices().stream().anyMatch(note -> note.contains("扫描件可保留为原件")));
      assertTrue(store.find("SCAN").isEmpty());
    }
    var streamed = new MockHttpServletResponse();
    var extraction = new ContractIntake.ExtractionSource("client", "扫描合同.pdf", true);
    try (var file = Files.newInputStream(scan)) {
      controller.extractFile(binaryRequest(json.writeValueAsBytes(extraction), file), streamed).getCallable().call();
    }
    var events = streamed.getContentAsString(StandardCharsets.UTF_8).lines().map(json::readTree).toList();
    assertEquals("progress", events.getFirst().path("type").asText());
    var result = events.getLast().path("result");
    assertEquals(1, result.path("progress").path("failedPages").get(0).asInt());
    var retryId = UUID.fromString(result.path("retryId").asText());
    var retry = new MockHttpServletResponse();
    controller.retryPages(retryId, retryRequest(json, 1), retry).getCallable().call();
    assertTrue(retry.getContentAsString(StandardCharsets.UTF_8).contains("\"failedPages\":[1]"));
    assertThrows(IllegalArgumentException.class,
        () -> controller.retryPages(retryId, retryRequest(json, 2), new MockHttpServletResponse()).getCallable().call());
    var other = new ContractIntakeController(intake, token -> new Actor("other"), writer, json);
    assertThrows(IllegalArgumentException.class,
        () -> other.retryPages(retryId, retryRequest(json, 1), new MockHttpServletResponse()).getCallable().call());
    controller.discardExtraction(retryId, retryRequest(json, 1));
    assertThrows(IllegalArgumentException.class,
        () -> controller.retryPages(retryId, retryRequest(json, 1), new MockHttpServletResponse()).getCallable().call());

    var reviewed = new ContractIntake.Content("已人工核对扫描版原件", null, null, null, null, null, null, null, null);
    var input = new ContractIntake.Registration("SCAN", "NO-SCAN", "扫描合同", "client", "扫描合同.pdf", null, reviewed, true);
    try (var file = Files.newInputStream(scan)) {
      assertEquals("SCAN", controller.recordFile(binaryRequest(json.writeValueAsBytes(input), file)).id());
    }
    var original = store.state("SCAN").orElseThrow().draft().original();
    assertEquals(Files.size(scan), original.size());
    assertEquals(-1, Files.mismatch(scan, originals.resolve(original.sha256())));
  }

  private static void verifyAsyncStream(ContractIntakeController controller, JsonMapper json) throws Exception {
    var metadata = json.writeValueAsBytes(new ContractIntake.ExtractionSource("client", "异步识别.txt", true));
    var text = "技术服务合同\n合同编号：ASYNC-1\n验收合格后付款。".getBytes(StandardCharsets.UTF_8);
    var body = ByteBuffer.allocate(Integer.BYTES + metadata.length + text.length)
        .putInt(metadata.length).put(metadata).put(text).array();
    var mvc = MockMvcBuilders.standaloneSetup(controller).build();
    var pending = mvc.perform(MockMvcRequestBuilders.post("/api/v1/contracts/intake/extractions")
        .contentType("application/octet-stream").header("Authorization", "Bearer fixture-token").content(body))
        .andExpect(MockMvcResultMatchers.request().asyncStarted()).andReturn();
    pending.getAsyncResult(5000);
    var response = mvc.perform(MockMvcRequestBuilders.asyncDispatch(pending))
        .andExpect(MockMvcResultMatchers.status().isOk()).andReturn().getResponse();
    var events = response.getContentAsString(StandardCharsets.UTF_8).lines().map(json::readTree).toList();
    assertEquals("progress", events.getFirst().path("type").asText());
    assertEquals("ASYNC-1", events.getLast().path("result").path("source").path("preview").path("candidate").path("number").asText());
  }

  private static MockHttpServletRequest binaryRequest(byte[] metadata, java.io.InputStream file) {
    var header = ByteBuffer.allocate(Integer.BYTES + metadata.length).putInt(metadata.length).put(metadata);
    var body = new SequenceInputStream(new ByteArrayInputStream(header.array()), file);
    var request = new MockHttpServletRequest("POST", "/api/v1/contracts/intake") {
      @Override public ServletInputStream getInputStream() { return new DelegatingServletInputStream(body); }
    };
    request.addHeader("Authorization", "Bearer fixture-token");
    request.setContentType("application/octet-stream");
    return request;
  }

  private static MockHttpServletRequest retryRequest(JsonMapper json, int page) {
    var request = new MockHttpServletRequest("POST", "/api/v1/contracts/intake/extractions/retry");
    request.addHeader("Authorization", "Bearer fixture-token");
    request.setContentType("application/json");
    request.setContent(json.writeValueAsBytes(new ContractIntake.RetryPages(java.util.List.of(page), true)));
    return request;
  }
}
