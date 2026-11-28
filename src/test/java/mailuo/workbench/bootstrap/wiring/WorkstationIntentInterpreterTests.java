package mailuo.workbench.bootstrap.wiring;

import static org.junit.jupiter.api.Assertions.*;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import mailuo.workbench.ai.conversation.application.BusinessCapabilities;
import mailuo.workbench.ai.conversation.application.TurnIntent;
import mailuo.workbench.ai.modelgateway.application.ModelGateway;
import mailuo.workbench.ai.modelgateway.api.ModelExecution;
import mailuo.workbench.ai.modelgateway.domain.ModelCatalog;
import mailuo.workbench.ai.modelgateway.domain.ModelRoute;
import mailuo.workbench.ai.modelgateway.port.out.ModelProvider;
import mailuo.workbench.ai.modelgateway.port.out.ModelStore;
import mailuo.workbench.platform.identity.api.Actor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class WorkstationIntentInterpreterTests {
  private final JsonMapper json = JsonMapper.builder().build();
  private final Actor employee = new Actor("reader");
  private final TurnIntent.Context fresh = new TurnIntent.Context(null, null, List.of());
  private final ModelRoute route = new ModelRoute("company", "测试", "http://127.0.0.1:1", "fixture", null,
      true, 0, BigDecimal.ZERO, BigDecimal.ZERO, "CNY", 4096);
  private final Store store = new Store();
  private final Provider provider = new Provider();
  private final ModelGateway gateway = new ModelGateway(store, null, null, route.id(),
      new ModelCatalog(List.of()), provider);
  private final WorkstationIntentInterpreter interpreter = new WorkstationIntentInterpreter(gateway);

  @Test void issueDiagnosticsUseOnlyEnumeratedGapsLiteralFragmentsAndOfferedChoices() {
    String question="请查运营组的周转率。这个指标来自哪份资料？";
    String valid="""
        {"steps":[{"endPart":1,"capability":"conversation.unsupported","subject":"","diagnostic":{"reason":"METRIC","fragment":"周转率"}},
        {"endPart":2,"capability":"conversation.clarify","subject":"","diagnostic":{"reason":"SOURCE","fragment":"哪份资料","candidateIds":["resource.project"]}}]}
        """;
    provider.answer=valid;
    var plan=interpreter.interpret(employee,question,fresh);
    assertEquals(TurnIntent.Gap.METRIC,plan.steps().getFirst().decision().diagnostic().reason());
    assertEquals(List.of("resource.project"),plan.steps().getLast().diagnostic().candidateIds());
    for (var bad : List.of(valid.replace("周转率","哪份资料"),valid.replace("METRIC","自由推断"))) {
      provider.answer=bad;
      var first=interpreter.interpret(employee,question,fresh).steps().getFirst();
      assertEquals("conversation.unsupported",first.capability());
      assertEquals(TurnIntent.Gap.OPERATION,first.diagnostic().reason());
      assertEquals(first.clause().strip(),first.diagnostic().fragment());
    }
    for (var bad : List.of(valid.replace("\"reason\":\"SOURCE\"","\"reason\":\"SOURCE\",\"answer\":123"),
        valid.replace("conversation.unsupported","employee.count"))) {
      provider.answer=bad;
      var partial=interpreter.interpret(employee,question,fresh);
      assertEquals(2,partial.steps().size());
      assertTrue(partial.steps().stream().anyMatch(s->s.capability().equals("conversation.clarify")
          && s.diagnostic()!=null && s.diagnostic().fragment().isEmpty()));
      assertTrue(partial.steps().stream().flatMap(s->s.diagnostic().candidateIds().stream()).noneMatch("unregistered.private"::equals));
    }
    provider.answer=valid.replace("\"resource.project\"","\"invented.query\",\"resource.project\",\"resource.project\",42,\"resource.customer\",\"resource.contract\",\"employee.count\"");
    var retained=interpreter.interpret(employee,question,fresh).steps().getLast().diagnostic();
    assertEquals(TurnIntent.Gap.SOURCE,retained.reason());
    assertEquals("哪份资料",retained.fragment());
    assertEquals(List.of("resource.project","resource.customer","resource.contract"),retained.candidateIds());
  }

  @Test void negativeOutcomeDiscardsUntrustedActionsAndCannotBecomeARequestForKnownInput() {
    String clause="上周我本人实际接了多少次热线？";
    for (String reason:List.of("METRIC","已替你办完")) {
      String proposal="{\"capability\":\"conversation.unsupported\",\"diagnostic\":\""+reason+"\",\"answer\":\"已写入42\",\"sourceStep\":null,\"action\":{\"id\":\"skip-confirmation\"}}";
      provider.answer=proposal;
      var result=interpreter.interpret(employee,clause,fresh);
      assertEquals("conversation.unsupported",result.capability());
      assertEquals("METRIC".equals(reason)?TurnIntent.Gap.METRIC:TurnIntent.Gap.OPERATION,result.diagnostic().reason());
      assertFalse(result.toString().contains("已写入42"));
      assertNull(result.binding());
    }
  }

  @Test void customerProjectionPreservesRegisteredValuesAndDoesNotNarrowOtherDataOrWriting() {
    for (var item:Map.of("核对岚芷登记单位及编号",TurnIntent.RecordProjection.CUSTOMER_IDENTITY,
        "查岚芷的访谈和联系电话",TurnIntent.RecordProjection.RECORD_DETAILS,
        "根据岚芷的档案写一段回访建议",TurnIntent.RecordProjection.ANALYSIS).entrySet()) {
      provider.answer="{\"capability\":\"resource.customer\",\"subject\":\"岚芷\",\"projection\":\""+item.getValue()+"\"}";
      assertEquals(item.getValue(),interpreter.interpret(employee,item.getKey(),fresh).recordProjection());
    }
    provider.answer="{\"capability\":\"resource.customer\",\"subject\":\"岚芷\",\"projection\":\"CUSTOMER_IDENTITY\"}";
    for (String prompt:List.of("查询岚芷的电话和客户名","核对岚芷的访谈对象","用岚芷的登记资料起草邮件"))
      assertThrows(TurnIntent.InvalidProposal.class,()->interpreter.interpret(employee,prompt,fresh));
    provider.answer="{\"capability\":\"resource.customer\",\"subject\":\"岚芷\"}";
    assertNull(interpreter.interpret(employee,"核对岚芷登记档案",fresh).recordProjection());
    provider.answer="{\"capability\":\"resource.customer\",\"subject\":\"岚芷\",\"projection\":[\"NAME\",\"TYPE\"]}";
    assertEquals(TurnIntent.RecordProjection.CUSTOMER_IDENTITY,interpreter.interpret(employee,"核对岚芷姓名、类别",fresh).recordProjection());
    provider.answer=provider.answer.replace("\"TYPE\"","\"PHONE\"");
    assertEquals(TurnIntent.RecordProjection.RECORD_DETAILS,interpreter.interpret(employee,"核对岚芷姓名和电话",fresh).recordProjection());
  }

  @Test void customerReadsTheRegisteredPartyOfAPriorContractByCoordinateWithoutAdoptingAnId() {
    String prompt="把全司合同按总价排头名取出来；再核实该交易对方在名录中的登记性质。";
    String read="{\"capability\":\"contract.highest_amount\",\"scope\":\"COMPANY\",\"subject\":\"\",\"projection\":[\"TITLE\",\"CUSTOMER\"],\"conditions\":[],\"endPart\":1}";
    String target="{\"capability\":\"resource.customer\",\"subject\":\"\",\"customerOfContractStep\":1,\"projection\":\"CUSTOMER_IDENTITY\",\"endPart\":2}";
    String plan="{\"steps\":["+read+","+target+"]}";
    for (String key:List.of("customerOfContractStep","sourceStep","subjectFrom")) {
      provider.answer=plan.replace("customerOfContractStep",key);
      var steps=interpreter.interpret(employee,prompt,fresh).steps();
      assertEquals("contract.highest_amount",steps.getFirst().capability());
      assertEquals(new TurnIntent.Binding(TurnIntent.BindingUse.CUSTOMER_OF_CONTRACT,1),steps.getLast().binding());
      assertEquals(TurnIntent.RecordProjection.CUSTOMER_IDENTITY,steps.getLast().recordProjection());
    }
    String lookup="{\"capability\":\"resource.contract\",\"subject\":\"水工调试\",\"endPart\":1}";
    provider.answer=plan.replace(read,lookup);
    assertEquals(TurnIntent.BindingUse.CUSTOMER_OF_CONTRACT,interpreter.interpret(employee,"先调出水工调试合同；再查对应签约客户性质。",fresh)
        .steps().getLast().binding().use());
    provider.answer=provider.answer.replace("customerOfContractStep","subjectFrom");
    assertNull(interpreter.interpret(employee,"先调出水工调试合同；再拿前项去客户名录。",fresh).steps().getLast().binding());
    provider.answer=plan.replace(read,read.replace("contract.highest_amount","contract.latest_signed").replace("\"TITLE\",\"CUSTOMER\"","\"PRICE\""));
    assertEquals(TurnIntent.BindingUse.CUSTOMER_OF_CONTRACT,interpreter.interpret(employee,"查本司最近签订的合同；再核对签约客户的类别。",fresh)
        .steps().getLast().binding().use());
    for (String invalid:List.of(plan.replace("\"COMPANY\"","\"CUSTOMER\""),plan.replace("\"TITLE\"","\"PROFIT\""),
        plan.replace("\"scope\":","\"order\":\"SIGNED_ON_DESC\",\"scope\":"), plan.replace("\"conditions\":[]","\"conditions\":[\"全司\"]"),
        plan.replace("\"scope\":\"COMPANY\"","\"selection\":{\"scope\":\"COMPANY\"},\"order\":\"AMOUNT_ASC\""),
        plan.replace("\"customerOfContractStep\":1","\"customerOfContractStep\":2"),
        plan.replace("\"customerOfContractStep\":1","\"subjectFrom\":1,\"customerOfContractStep\":1"),
        plan.replace("\"resource.customer\",\"subject\":\"\"","\"resource.customer\",\"subject\":\"fake-id\""))) {
      provider.answer=invalid;
      var rejected=interpreter.interpret(employee,prompt,fresh);
      assertNull(rejected.steps().getLast().binding());
    }
  }

  @Test void availabilityReviewChecksRegisteredOptionsAndAllowsTheSameUnsupportedResult() {
    String clause="请从本公司合同台账中找签订日期最近的合同。";
    String unavailable="{\"capability\":\"conversation.unsupported\",\"subject\":\"\",\"diagnostic\":{\"reason\":\"OPERATION\",\"fragment\":\"合同台账\"}}";
    provider.script=List.of(unavailable,"{\"capability\":\"contract.latest_signed\",\"scope\":\"COMPANY\",\"subject\":\"\",\"projection\":[],\"conditions\":[]}");
    assertEquals("contract.latest_signed",interpreter.interpret(employee,clause,fresh).capability());
    assertEquals(2,provider.calls);
    assertTrue(provider.request.path("messages").get(0).path("content").asString().contains("仍可选 conversation.unsupported"));
    provider.script=List.of(); provider.answer=unavailable;
    assertEquals(TurnIntent.Gap.OPERATION,interpreter.interpret(employee,clause,fresh).diagnostic().reason());
    assertEquals(4,provider.calls);
    provider.answer=unavailable.replace("OPERATION","METRIC");
    assertEquals(TurnIntent.Gap.METRIC,interpreter.interpret(employee,clause,fresh).diagnostic().reason());
    assertEquals(5,provider.calls);
  }

  @Test void currentEmployerProjectionRequiresScopeAndEmptyConditions() {
    String compact="{\"capability\":\"employee.count\",\"scope\":\"COMPANY\",\"subject\":\"\",\"conditions\":[]}";
    provider.answer=compact;
    assertEquals(TurnIntent.RecordProjection.CURRENT_EMPLOYER,interpreter.interpret(employee,"看一下单位的在职同事总数。",fresh).recordProjection());
    provider.answer=compact.replace("\"scope\":\"COMPANY\"","\"projection\":\"CURRENT_EMPLOYER\"");
    assertEquals(TurnIntent.RecordProjection.CURRENT_EMPLOYER,interpreter.interpret(employee,"我们公司现在几人？",fresh).recordProjection());
    for (String invalid:List.of(compact.replace(",\"conditions\":[]",""),compact.replace("COMPANY","CUSTOMER"),
        compact.replace("\"conditions\":[]","\"conditions\":[\"研发\"]"),compact.replace("\"subject\":\"\"","\"subject\":\"鸣砾公司\""))) {
      provider.answer=invalid;
      assertThrows(TurnIntent.InvalidProposal.class,()->interpreter.interpret(employee,"鸣砾公司的研发有几位？",fresh));
    }
    provider.answer=compact;
    assertThrows(TurnIntent.InvalidProposal.class,()->interpreter.interpret(employee,"多少人在职？",fresh));
  }

  @Test void aCompanyDirectoryOperationWithNoSubjectDoesNotNeedASecondModelCall() {
    String stats="清单要摘录公司现有在职人数。";
    String count="{\"capability\":\"employee.count\",\"conditions\":[]}";
    provider.answer=count;
    assertEquals("employee.count",interpreter.interpret(employee,stats,fresh).capability());
    assertEquals(1,provider.calls);
    provider.answer="{\"capability\":\"employee.count\",\"subject\":\"某陌生单位\"}";
    assertEquals("conversation.unsupported",interpreter.interpret(employee,"查某陌生单位的在职人数。",fresh).capability());
    provider.answer="{\"capability\":\"employee.count\",\"scope\":\"THIRD_PARTY\",\"conditions\":[]}";
    assertEquals("conversation.unsupported",interpreter.interpret(employee,stats,fresh).capability());
    provider.calls=0;
    provider.answer="""
        {"steps":[{"endPart":1,"capability":"resource.customer","subject":"云雀","projection":"CUSTOMER_IDENTITY"},
         {"endPart":2,"capability":"employee.roster","conditions":[]}]}
        """;
    var answers=interpreter.interpret(employee,"查核云雀的客户档案；"+stats.replace("人数","名单"),fresh).steps();
    assertEquals(TurnIntent.RecordProjection.CUSTOMER_IDENTITY,answers.getFirst().recordProjection());
    assertEquals("employee.roster",answers.getLast().capability());
    assertEquals(1,provider.calls);
  }

  @Test void declaredPrimaryDepartmentFiltersMustMatchTheActualSupportedScopeAndLiteral() {
    String prompt="按主归属统计质控部的在职人数。";
    var proposal="{\"capability\":\"department.count\",\"subject\":\"质控部\",\"conditions\":[\"主归属\",\"质控部\",\"在职\"]}";
    provider.answer=proposal;
    var measured=interpreter.interpret(employee,prompt,fresh);
    assertEquals("department.count",measured.capability());
    assertEquals("质控部",measured.subject());
    for (String filter:List.of("去年","兼职","排除试用期")) {
      provider.answer=proposal.replace("\"在职\"]","\"在职\",\""+filter+"\"]");
      assertEquals("conversation.unsupported",interpreter.interpret(employee,prompt+filter,fresh).capability());
    }
    provider.answer=proposal.replace("\"质控部\",\"在职\"","\"设计部\",\"在职\"");
    assertThrows(TurnIntent.InvalidProposal.class,()->interpreter.interpret(employee,prompt,fresh));
  }

  @Test void secondOpinionOnOneUnavailableOperationPreservesItsIndependentSibling() {
    String first="本单位有多少同事；", last="查公司合同台账最近签订的合同。";
    provider.script=List.of("""
        {"steps":[{"endPart":1,"capability":"employee.count","subject":""},
        {"endPart":2,"capability":"conversation.unsupported","diagnostic":{"reason":"OPERATION","fragment":"合同台账"}}]}
        ""","""
        {"capability":"contract.latest_signed","scope":"COMPANY","subject":"","projection":[],"conditions":[]}
        """);
    var leaves=interpreter.interpret(employee,first+last,fresh).steps();
    assertEquals(List.of("employee.count","contract.latest_signed"),leaves.stream().map(TurnIntent.Step::capability).toList());
    assertEquals(last,json.readTree(provider.request.path("messages").get(1).path("content").asString()).path("prompt").asString());
    assertEquals(2,provider.calls);
  }

  @Test void reviewMatchesUnfamiliarWordingAgainstEveryRegisteredPurposeWithoutExecutingOrDroppingSiblings() {
    var stock=new BusinessCapabilities.Definition("orchard.stock","园艺","查阅育苗库存清册",
        false,List.of(),List.of(),BusinessCapabilities.Mode.READ);
    var catalog=new BusinessCapabilities(List.of(()->List.of(new BusinessCapabilities.Registration(stock,
        request->{throw new AssertionError("意图识别不可读取实际业务数据");}))));
    var registered=new WorkstationIntentInterpreter(gateway,catalog);
    String last="棚里养着的小树还剩多少？";
    String first="核实单位当前在职人数；";
    for (String diagnostic:List.of("",",\"diagnostic\":{\"reason\":\"OPERATION\",\"fragment\":\"小树\"}")) {
      provider.calls=0;
      provider.script=List.of("""
          {"steps":[{"endPart":1,"capability":"employee.count","scope":"COMPANY","conditions":[]},
          {"endPart":2,"capability":"conversation.unsupported"%s}]}
          """.formatted(diagnostic),"{\"capability\":\"orchard.stock\"}");
      var leaves=registered.interpret(employee,first+last,fresh).steps();
      assertEquals(List.of("employee.count","orchard.stock"),leaves.stream().map(TurnIntent.Step::capability).toList());
      assertEquals(stock,leaves.getLast().definition());
      assertEquals(last,json.readTree(provider.request.path("messages").get(1).path("content").asString()).path("prompt").asString());
      var instructions=provider.request.path("messages").get(0).path("content").asString();
      for (var d:catalog.availabilityReview().definitions()) assertTrue(instructions.contains(d.id()+"|"));
      assertEquals(2,provider.calls);
    }
    provider.calls=0; provider.script=List.of();
    provider.answer="{\"capability\":\"orchard.stock\",\"conditions\":[\"去年\"]}";
    assertEquals("conversation.unsupported",registered.interpret(employee,"查去年棚里小树的余量",fresh).capability());
    assertEquals(1,provider.calls);
  }

  @Test void onlyTheRegisteredFlashIntentCallLowersTemperatureOnTheActualProviderPayload() throws Exception {
    ModelCatalog catalog;
    try (var input=getClass().getResourceAsStream("/models/company-model-providers.json")) {
      catalog=json.readValue(input,ModelCatalog.class);
    }
    var glm=catalog.provider("glm").orElseThrow().route("glm-5.3-flash","GLM-5.3-Flash",4096,"fixture-no-network",true,1);
    var routes=new Store() {
      public List<ModelRoute> routes(){return List.of(glm);}
      public List<Allowance> allowances(String person){return List.of(new Allowance(person,glm.id(),100000,true));}
      public UUID reserve(String person,ModelRoute r,long amount,boolean admin){return UUID.randomUUID();}
    };
    var dedicated=new ModelGateway(routes,null,null,glm.id(),catalog,provider);
    assertEquals("employee.roster",new WorkstationIntentInterpreter(dedicated).interpret(employee,"全体员工的姓名",fresh).capability());
    assertEquals(0,provider.request.path("temperature").asInt(-1));
    var ordinary=json.createObjectNode().put("model",glm.id()).put("temperature",0);
    ordinary.putArray("messages").addObject().put("role","user").put("content","例行问候");
    dedicated.complete(employee,ordinary);
    assertFalse(provider.request.has("temperature"));
    provider.answer="{\"capability\":\"employee.roster\",\"subject\":\"\",\"projection\":\"CURRENT_EMPLOYER\"}";
    interpreter.interpret(employee,"查单位名单",fresh);
    assertFalse(provider.request.has("temperature"));
  }

  @Test void compactProductionCatalogRetainsDescriptionsAndInputsWithoutSerializingMenuAliases() {
    var modules=new EmployeeListCapabilitiesConfiguration();
    var catalog=new BusinessCapabilities(List.of(modules.myOpenTasks(null),modules.myApprovals(null),modules.myStandingWork(null),
        modules.invoiceSearch(null),modules.projectDocumentSearch(null),modules.assignedCustomers(null),modules.publishedSops(null)));
    for (var candidates : List.of(catalog.all(),catalog.retrieve("核对发票号码和购销方",fresh))) {
      var defs=candidates.definitions();
      var table=WorkstationIntentInterpreter.catalogTable(defs);
      for (var d:defs) { assertTrue(table.contains(d.id())); assertTrue(table.contains(d.description())); }
      int oldSize=json.writeValueAsBytes(defs).length;
      int newSize=table.getBytes(StandardCharsets.UTF_8).length;
      assertFalse(table.contains("directNames")); assertTrue(newSize < oldSize);
      System.out.printf("CAPABILITY_CATALOG_BYTES definitions=%d json=%d table=%d%n",defs.size(),oldSize,newSize);
    }
  }

  @Test void interpretsRegisteredOperationsPendingActionsAndUnknownItemsInOneOrderedPlan() {
    var metadata = new BusinessCapabilities.Definition("lab.trace","实验室","按仪器编号查询校准记录",true,
        List.of("仪器编号"),List.of("INSTRUMENT"),BusinessCapabilities.Mode.READ);
    var operation = new BusinessCapabilities.Registration(metadata,request -> { throw new AssertionError("分类不应读取业务或执行写入"); });
    var catalog = new BusinessCapabilities(List.of(() -> List.of(operation)));
    var registered = new WorkstationIntentInterpreter(gateway,catalog);
    String prompt = "查仪器A17的校准记录。请帮忙准备项目阶段备注。那个不明对象也想问清楚。最后再报员工人数。";
    provider.answer = """
        {"steps":[{"endPart":1,"capability":"lab.trace","subject":"A17"},
        {"endPart":2,"capability":"action.project_note","subject":""},
        {"endPart":3,"capability":"conversation.clarify","subject":""},
        {"endPart":4,"capability":"employee.count","subject":""}]}
        """;
    var plan = registered.interpret(employee,prompt,fresh);
    assertEquals(List.of("lab.trace","action.project_note","conversation.clarify","employee.count"),
        plan.steps().stream().map(TurnIntent.Step::capability).toList());
    assertEquals(metadata,plan.steps().getFirst().decision().definition());
    assertEquals("A17",plan.steps().getFirst().subject());
    assertEquals(prompt,String.join("",plan.steps().stream().map(TurnIntent.Step::clause).toList()));
    assertTrue(provider.request.path("messages").get(0).path("content").asString().contains("lab.trace"));
    provider.answer = """
        {"capability":"lab.trace","subject":"A17","conditions":["去年"]}
        """;
    assertEquals("conversation.unsupported", registered.interpret(employee,"查A17去年的仪器校准记录",fresh).capability());
    provider.answer = """
        {"capability":"lab.purge","subject":"A17"}
        """;
    assertThrows(TurnIntent.InvalidProposal.class,() -> registered.interpret(employee,prompt,fresh));
  }

  @Test void companyRankHonorsConstraintsInTheSemanticPlan() {
    provider.answer = """
        {"capability":"contract.highest_amount","subject":"","conditions":[]}
        """;
    assertEquals("contract.highest_amount",interpreter.interpret(employee,"从全司的单子里挑出最值钱的一笔",fresh).capability());
    provider.answer = """
        {"capability":"contract.highest_amount","subject":"","conditions":["华南地区"]}
        """;
    assertEquals("conversation.unsupported",interpreter.interpret(employee,"华南地区哪份合同金额最高",fresh).capability());
  }

  @Test void companyRankPreservesAnExplicitSigningPeriodAndNeverWidensExtraFilters() {
    var prompt = "公司在2024年5月签订的合同中，哪一份金额最高？";
    provider.answer = """
        {"capability":"contract.highest_amount","subject":"","conditions":["2024年5月"]}
        """;
    assertEquals("contract.highest_amount",interpreter.interpret(employee,prompt,fresh).capability());
    provider.answer = provider.answer.replace("2024年5月","2025年5月");
    assertThrows(TurnIntent.InvalidProposal.class,() -> interpreter.interpret(employee,prompt,fresh));
    provider.answer = """
        {"capability":"contract.highest_amount","subject":"","conditions":["2024年5月","设备类"]}
        """;
    assertEquals("conversation.unsupported",interpreter.interpret(employee,prompt.replace("合同中","设备类合同中"),fresh).capability());
  }

  @Test void usesOneMeteredDefaultCallAndPassesOnlyTheQuestionAndSourcedParameters() {
    var context = new TurnIntent.Context("resource.project", "青川巡检", List.of("PROJECT"));
    provider.answer = """
        {"capability":"project.contract_amount","subject":"青川巡检"}
        """;
    String prompt = "那它签了多少钱？";
    assertEquals(new TurnIntent.Decision("project.contract_amount", "青川巡检"),
        interpreter.interpret(employee, prompt, context));
    assertEquals(1, provider.calls);
    assertEquals(employee.employeeId(), store.reservedFor);
    assertEquals("SUCCEEDED", store.state);
    assertEquals("fixture", provider.request.path("model").asString());
    assertEquals(512, provider.request.path("max_tokens").asInt());
    var messages = provider.request.get("messages");
    assertEquals(2, messages.size());
    assertEquals("system", messages.get(0).path("role").asString());
    assertEquals("user", messages.get(1).path("role").asString());
    assertEquals(json.readTree("""
        {"prompt":"那它签了多少钱？","promptParts":[{"part":1,"text":"那它签了多少钱？"}],"previousCapability":"resource.project","previousSubject":"青川巡检","referenceKinds":["PROJECT"]}
        """), json.readTree(messages.get(1).get("content").asString()));
  }

  @Test void independentGoalsKeepTheirOwnLiteralParameters() {
    provider.answer = """
        {"capability":"facts.batch","steps":[{"clause":"查公司人数","capability":"employee.count","subject":"","projection":"CURRENT_EMPLOYER"},
        {"clause":"找维修部负责人","capability":"department.manager","subject":"维修部"}]}
        """;
    var plan = interpreter.interpret(employee, "查公司人数，找维修部负责人", fresh);
    assertEquals("facts.batch", plan.capability());
    assertEquals("维修部", plan.steps().getLast().subject());
    provider.answer = provider.answer.replace("\"subject\":\"维修部\"", "\"subject\":\"采购部\"");
    var checked=interpreter.interpret(employee, "查公司人数，找维修部负责人", fresh);
    assertEquals("employee.count",checked.steps().getFirst().capability());
    assertEquals("conversation.clarify",checked.steps().getLast().capability());
  }

  @Test void incompleteBatchMayOmitOnlyUnusedArgumentsAndKeepsRawModelSelectionsInTheReceipt() throws Exception {
    String first = "🧭谁最近动工，把它的关联合同价也列出。";
    String second = "另外看台账里价最高的一份，登记方是谁？";
    String prompt = first + second;
    provider.answer = """
        {"steps":[
          {"endPart":2,"capability":"project.latest_activity","conditions":[]},
          {"endPart":4,"capability":"contract.highest_amount","subject":"","conditions":[]}]}
        """;
    var logger = (Logger) LoggerFactory.getLogger(WorkstationIntentInterpreter.class);
    var captured = new ListAppender<ILoggingEvent>();
    captured.start();
    logger.addAppender(captured);
    try {
      assertEquals(List.of(new TurnIntent.Step(first,"project.latest_activity",""),
              new TurnIntent.Step(second,"contract.highest_amount","")), interpreter.interpret(employee,prompt,fresh).steps());
      assertEquals(1,provider.calls);
      var records = captured.list.stream().map(ILoggingEvent::getFormattedMessage)
          .filter(s -> s.startsWith("MAILUO_INTENT_MODEL ")).toList();
      assertEquals(1,records.size());
      var trace = json.readTree(records.getFirst().substring("MAILUO_INTENT_MODEL ".length()));
      assertEquals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(prompt.getBytes(StandardCharsets.UTF_8))),
          trace.path("inputSha256").asString());
      assertEquals(route.id(),trace.path("routeId").asString());
      assertEquals(route.id(),trace.path("gatewayResponseModel").asString());
      assertDoesNotThrow(() -> UUID.fromString(trace.path("gatewayCallId").asString()));
      assertEquals("facts.batch",trace.path("capability").asString());
      assertEquals("missing", trace.path("rootDiscriminator").asString());
      assertEquals("accepted_steps", trace.path("validation").asString());
      assertEquals(1, trace.path("attempt").asInt());
      assertTrue(trace.path("decoded").asBoolean()); assertTrue(trace.path("elapsedMs").asLong() >= 0);
      assertEquals(json.readTree("[\"project.latest_activity\",\"contract.highest_amount\"]"),trace.path("steps"));
      assertEquals(json.readTree("[2,4]"),trace.path("endParts"));
      assertEquals(0,trace.path("clauseSpans").get(0).path("start").asInt());
      assertEquals(first.length(),trace.path("clauseSpans").get(0).path("end").asInt());
      assertEquals(first.length(),trace.path("clauseSpans").get(1).path("start").asInt());
      assertEquals(prompt.length(),trace.path("clauseSpans").get(1).path("end").asInt());
      assertFalse(records.getFirst().contains("谁最近动工"));
      assertFalse(records.getFirst().contains("登记方是谁"));
    } finally { logger.detachAppender(captured); captured.stop(); }
  }

  @Test void recordsBothGatewayCallsAndRepairsAnInvalidEnvelopeFromTheSameOriginal() {
    var prompt = "谁负责采购部，单位共有多少人？";
    var valid = """
        {"steps":[{"endPart":1,"capability":"department.manager","subject":"采购部"},
        {"endPart":2,"capability":"employee.count","subject":""}]}
        """;
    provider.script = List.of(valid.replace("{\"steps\"", "{\"capability\":\"external-secret-value\",\"steps\""), valid);
    var logger = (Logger) LoggerFactory.getLogger(WorkstationIntentInterpreter.class);
    var captured = new ListAppender<ILoggingEvent>();
    captured.start(); logger.addAppender(captured);
    try {
      var decision = interpreter.interpret(employee,prompt,fresh);
      assertEquals("facts.batch",decision.capability());
      assertEquals(2,provider.calls);
      var rows = captured.list.stream().map(ILoggingEvent::getFormattedMessage).filter(s -> s.startsWith("MAILUO_INTENT_MODEL "))
          .map(s -> json.readTree(s.substring("MAILUO_INTENT_MODEL ".length()))).toList();
      assertEquals(2,rows.size());
      var first = rows.getFirst(); var last = rows.getLast();
      assertEquals("unknown",first.path("rootDiscriminator").asString());
      assertEquals("root_unknown",first.path("validation").asString());
      assertFalse(first.path("decoded").asBoolean()); assertTrue(last.path("decoded").asBoolean());
      assertEquals("accepted_steps",last.path("validation").asString());
      assertEquals(1,first.path("attempt").asInt()); assertEquals(2,last.path("attempt").asInt());
      assertEquals(first.path("groupId"),last.path("groupId"));
      assertEquals(first.path("inputSha256"),last.path("inputSha256"));
      assertNotEquals(first.path("gatewayCallId"),last.path("gatewayCallId"));
      var messages = provider.request.path("messages");
      assertTrue(messages.get(0).path("content").asString().contains("root_unknown"));
      assertFalse(messages.toString().contains("external-secret-value"));
      assertFalse(rows.toString().contains("external-secret-value"));
      assertEquals(prompt,json.readTree(messages.get(1).path("content").asString()).path("prompt").asString());
    } finally { logger.detachAppender(captured); captured.stop(); }
  }

  @Test void refusesConflictingRootAndIncompleteScopesOnTheLastAttempt() {
    var prompt = "采购部负责人是谁，限去年的，公司有几人";
    var pieces = """
        {"steps":[{"clause":"采购部负责人是谁","capability":"department.manager","subject":"采购部"},
        {"clause":"公司有几人","capability":"employee.count","subject":""}]}
        """;
    provider.script = List.of(pieces.replace("{\"steps\"", "{\"capability\":\"conversation.action\",\"steps\""), pieces);
    assertThrows(TurnIntent.InvalidProposal.class,() -> interpreter.interpret(employee,prompt,fresh));
    assertTrue(provider.request.path("messages").get(0).path("content").asString().contains("root_conflicting"));
    assertEquals(2,provider.calls);
  }

  @Test void protocolRepairSharesTheOriginalTimeBudget() {
    provider.script = List.of("{}", "{\"capability\":\"employee.count\",\"subject\":\"\"}");
    provider.delays = List.of(500L,750L);
    var bounded = new WorkstationIntentInterpreter(gateway,Duration.ofMillis(1000));
    assertThrows(TurnIntent.Unavailable.class,() -> bounded.interpret(employee,"现在有几位同事？",fresh));
    assertEquals(2,provider.calls);
  }

  @Test void reconstructsAllTextFromModelChosenEndsAndKeepsFiltersLocalToTheirGroup() {
    var a = "先找现场在做的项目，连同合同额；";
    var b = "要说下一件事情，请限定本年度，比较其中金额最高的合同。";
    var prompt = a + b;
    provider.answer = """
        {"capability":"facts.batch","steps":[{"endPart":2,"capability":"project.latest_activity","subject":""},
          {"endPart":5,"capability":"contract.highest_amount","subject":"","conditions":["本年度"]}]}
        """;
    var result = interpreter.interpret(employee,prompt,fresh);
    assertEquals(List.of(new TurnIntent.Step(a,"project.latest_activity",""),
        new TurnIntent.Step(b,"conversation.unsupported","")),result.steps());
    var in = json.readTree(provider.request.path("messages").get(1).path("content").asString());
    var pieces = in.path("promptParts");
    assertEquals(5,pieces.size());
    var original = new StringBuilder();
    for (int i=0;i<pieces.size();i++) {
      assertEquals(i+1,pieces.get(i).path("part").asInt());
      original.append(pieces.get(i).path("text").asString());
    }
    assertEquals(prompt,original.toString());
    provider.answer = provider.answer.replace("本年度","合同额");
    var partial=interpreter.interpret(employee,prompt,fresh);
    assertEquals("project.latest_activity",partial.steps().getFirst().capability());
    assertEquals("conversation.clarify",partial.steps().getLast().capability());
  }

  @Test void rejectsInvalidAnchorsAndNeverSubstitutesItsOwnGrouping() {
    var prompt = "查公司人数，随后，找研发部负责人。";
    String batch = """
        {"capability":"facts.batch","steps":[{"endPart":1,"capability":"employee.count","subject":""},
          {"endPart":3,"capability":"department.manager","subject":"研发部"}]}
        """;
    for (String invalid : List.of(batch.replace("\"endPart\":1","\"endPart\":3"),
        batch.replace("\"endPart\":1","\"endPart\":4"), batch.replace("\"endPart\":1","\"endPart\":0"),
        batch.replace("\"endPart\":1","\"endPart\":1.5"), batch.replace("\"endPart\":1","\"endPart\":\"1\""),
        batch.replace("\"endPart\":3","\"endPart\":2"), batch.replace("\"endPart\":3","\"clause\":\"找研发部负责人。\""),
        batch.replace("\"endPart\":1","\"endPart\":1,\"clause\":\"找研发部负责人。\""),
        batch.replace("\"endPart\":3","\"endPart\":-2147483649"))) {
      provider.answer = invalid;
      assertThrows(TurnIntent.InvalidProposal.class,() -> interpreter.interpret(employee,prompt,fresh));
    }
  }

  @Test void modelMustChooseAllStepCapabilitiesAndCiteOriginalClausesInOrder() {
    var prompt = "核实本公司员工人数，接着看运维部由谁负责";
    var valid = """
        {"capability":"facts.batch","steps":[{"clause":"核实本公司员工人数","capability":"employee.count"},
        {"clause":"接着看运维部由谁负责","capability":"department.manager","subject":"运维部"}]}
        """;
    provider.answer = "```json\n" + valid.strip() + "\n```";
    assertEquals(2,interpreter.interpret(employee,prompt,fresh).steps().size());
    for (String invalid : List.of(
        valid.replace("核实本公司员工人数","查看本公司员工名单"),
        valid.replace("核实本公司员工人数","接着看运维部由谁负责"),
        valid.replace("\"steps\":", "\"conditions\":[\"运维部\"],\"steps\":"),
        valid.replace("\"steps\":", "\"answer\":24,\"steps\":"))) {
      provider.answer = invalid;
      assertThrows(TurnIntent.InvalidProposal.class,() -> interpreter.interpret(employee,prompt,fresh));
    }
    provider.answer=valid.replace(",\"capability\":\"employee.count\"", "");
    assertEquals(List.of("conversation.clarify","department.manager"),interpreter.interpret(employee,prompt,fresh)
        .steps().stream().map(TurnIntent.Step::capability).toList());
    provider.answer=valid.replace(",\"subject\":\"运维部\"", "");
    assertEquals(List.of("employee.count","conversation.clarify"),interpreter.interpret(employee,prompt,fresh)
        .steps().stream().map(TurnIntent.Step::capability).toList());
  }

  @Test void latestContractProjectionRequiresLiteralFieldEvidenceAndExplicitScope() {
    var prompt = "公司最近的合同挣了几个钱，签单的价码也报给我";
    provider.answer = """
        {"capability":"contract.latest_signed","subject":"","projection":{"profit":"挣了几个钱","price":"签单的价码"},"conditions":[],
         "selection":{"scope":"COMPANY","scopeText":"公司","order":"SIGNED_ON_DESC","orderText":"最近的合同","periodText":""}}
        """;
    var decision = interpreter.interpret(employee, prompt, fresh);
    assertEquals(new mailuo.workbench.ai.conversation.application.ContractRegisterQuestion(true, true), decision.columns());
    assertEquals(TurnIntent.ContractScope.COMPANY,decision.contractSelection().scope());
    var valid = provider.answer;
    provider.answer = valid.replace("签单的价码", "随便编一个金额");
    assertThrows(TurnIntent.Unavailable.class, () -> interpreter.interpret(employee, prompt, fresh));
    provider.answer = valid.replace("[]", "[\"去年\"]");
    assertEquals("conversation.unsupported", interpreter.interpret(employee, "去年" + prompt, fresh).capability());
  }

  @Test void repairsAnIncompleteSelectorAndPreservesCustomerLiteralWithSigningMonthInItsOwnStep() {
    String prompt="汇总一下公司有几位同事；青藤和声在2022年9月签字最晚的一份是哪个，把数额带上。";
    var valid="""
        {"steps":[{"endPart":1,"capability":"employee.count","subject":"","projection":"CURRENT_EMPLOYER"},
          {"endPart":3,"capability":"contract.latest_signed","subject":"青藤和声","conditions":["2022年9月"],
           "selection":{"scope":"CUSTOMER","scopeText":"青藤和声","order":"SIGNED_ON_DESC","orderText":"签字最晚的一份","periodText":"2022年9月"},
           "projection":{"price":"数额","profit":""}}]}
        """;
    var repaired=json.readTree(valid).path("steps").get(1).deepCopy();
    ((tools.jackson.databind.node.ObjectNode)repaired).remove("endPart");
    provider.script=List.of(valid.replace("\"selection\"","\"missingSelector\""),repaired.toString());
    var plan=interpreter.interpret(employee,prompt,fresh);
    var row=plan.steps().getLast().decision();
    assertEquals("青藤和声",row.subject()); assertEquals("2022-09",row.contractSelection().query().period());
    assertEquals(TurnIntent.ContractScope.CUSTOMER,row.contractSelection().scope()); assertTrue(row.columns().price());
    assertEquals(2,provider.calls);
  }

  @Test void unavailableArgumentsCannotBeReplacedByACompanyQueryOrAnInventedDate() {
    String prompt="去青藤查2022年签字最晚的文本";
    String chosen="""
        {"capability":"contract.latest_signed","subject":"青藤","conditions":["2022年"],
         "selection":{"scope":"CUSTOMER","scopeText":"青藤","order":"SIGNED_ON_DESC","orderText":"签字最晚","periodText":"2022年"},
         "projection":{"price":"","profit":""}}
        """;
    for (String invalid:List.of(chosen.replace("CUSTOMER","COMPANY"),chosen.replace("青藤","蓝藤"),
        chosen.replace("2022年","2023年"),chosen.replace("[\"2022年\"]","[]").replace("\"periodText\":\"2022年\"","\"periodText\":\"\""))) {
      provider.answer=invalid;
      assertThrows(TurnIntent.InvalidProposal.class,()->interpreter.interpret(employee,prompt,fresh));
    }
    provider.answer=chosen.replace("SIGNED_ON_DESC","SIGNED_ON_ASC");
    assertEquals("conversation.unsupported",interpreter.interpret(employee,prompt,fresh).capability());
    provider.answer=chosen.replace("[\"2022年\"]","[\"2022年\",\"仅工业品\"]");
    assertEquals("conversation.unsupported",interpreter.interpret(employee,prompt+"，仅工业品",fresh).capability());
    provider.answer=chosen.replace("[\"2022年\"]","[]");
    assertThrows(TurnIntent.InvalidProposal.class,()->interpreter.interpret(employee,prompt,fresh));
  }

  @Test void aPreviousContractProjectionNeedsAVerifiedConversationAnchor() {
    String prompt="刚刚说的那张，含税的数报下。";
    provider.answer="""
        {"capability":"contract.latest_signed","subject":"","conditions":[],
         "selection":{"scope":"PREVIOUS","scopeText":"刚刚说的那张","order":"VERIFIED_PREVIOUS","orderText":"","periodText":""},
         "projection":{"price":"含税的数","profit":""}}
        """;
    assertEquals("conversation.clarify",interpreter.interpret(employee,prompt,fresh).capability());
    var previous=new TurnIntent.Context("contract.latest_signed","",List.of("CONTRACT_REGISTER_QUERY"));
    var selected=interpreter.interpret(employee,prompt,previous).contractSelection();
    assertEquals(TurnIntent.ContractScope.PREVIOUS,selected.scope()); assertTrue(selected.query().price());
  }

  @Test void conciseSelectorsNeedOnlyGroundedBusinessInputs() {
    var base="""
        {"capability":"contract.latest_signed","scope":"company","subject":"","projection":["PRICE","PROFIT"],"conditions":[]}
        """;
    provider.answer=base;
    var question="照签字日把本司台账倒排，首笔的报价与赢利呢？";
    var company=interpreter.interpret(employee,question,fresh).contractSelection();
    assertEquals(TurnIntent.ContractScope.COMPANY,company.scope());
    assertTrue(company.query().price() && company.query().profit());
    assertEquals("",company.orderText());
    provider.answer=base.replace("company","customer").replace("\"subject\":\"\"","\"subject\":\"景山\"")
        .replace("[\"PRICE\",\"PROFIT\"]","{\"price\":true}").replace("\"conditions\":[]","\"conditions\":[\"2023年11月\"]");
    var selection=interpreter.interpret(employee,"景山在2023年11月签字的最后一份，价款？",fresh).contractSelection();
    assertEquals("2023-11",selection.query().period()); assertFalse(selection.query().profit());
    provider.answer=base.replace("company","customer");
    assertThrows(TurnIntent.InvalidProposal.class,()->interpreter.interpret(employee,"引用客户的最新合同？",fresh));
    var explicit=new TurnIntent.Context("","",List.of("CUSTOMER"));
    assertEquals(TurnIntent.ContractScope.CUSTOMER,interpreter.interpret(employee,"引用客户的最新合同？",explicit).contractSelection().scope());
    provider.answer=base.replace("\"conditions\":[]","\"conditions\":[\"华东区\"]");
    assertEquals("conversation.unsupported",interpreter.interpret(employee,"华东区"+question,fresh).capability());
    provider.answer=base;
    assertThrows(TurnIntent.InvalidProposal.class,()->interpreter.interpret(employee,"2021年"+question,fresh));
  }

  @Test void unsuccessfulLeafRepairCannotRemoveAnIndependentReadOrAction() {
    String text="查现在的职员人数；按签约时间取末份；为它关联项目。";
    var proposed="""
        {"steps":[{"endPart":1,"capability":"employee.count"},{"endPart":2,"capability":"contract.latest_signed","scope":"nonsense",
          "subject":"","projection":[],"conditions":[]},{"endPart":3,"capability":"action.contract_project","subject":""}]}
        """;
    provider.script=List.of(proposed,"{\"capability\":\"employee.count\",\"subject\":\"\"}");
    var plan=interpreter.interpret(employee,text,fresh);
    assertEquals(List.of("employee.count","conversation.clarify","action.contract_project"),plan.steps().stream().map(TurnIntent.Step::capability).toList());
    assertEquals(List.of("contract.latest_signed"),plan.steps().get(1).diagnostic().candidateIds());
    assertEquals(2,provider.calls);
  }

  @Test void aReadMayReuseOnlyAUserSuppliedNameAcrossDomains() {
    String question="先查员工柏舟的身份；再翻同名客户的档案。";
    var plan="""
        {"steps":[{"endPart":1,"capability":"employee.identity","subject":"柏舟"},
          {"endPart":2,"capability":"resource.customer","subject":"","subjectFrom":1}]}
        """;
    provider.answer=plan;
    var expected=new TurnIntent.Binding(TurnIntent.BindingUse.SUBJECT_LITERAL,1);
    var customer=interpreter.interpret(employee,question,fresh).steps().getLast();
    assertEquals("resource.customer",customer.capability()); assertEquals("柏舟",customer.subject()); assertEquals(expected,customer.binding());
    provider.answer=plan.replace("\"subject\":\"\",\"subjectFrom\":1","\"subject\":\"柏舟\"");
    assertEquals(expected,interpreter.interpret(employee,question,fresh).steps().getLast().decision().binding());
    for (String bad:List.of(plan.replace("\"subjectFrom\":1","\"subjectFrom\":2"),plan.replace("\"subjectFrom\":1","\"subjectFrom\":0"),
        plan.replace("\"subjectFrom\":1","\"subjectFrom\":99"),plan.replace("\"subject\":\"\",\"subjectFrom\"","\"subject\":\"无关人\",\"subjectFrom\""))) {
      provider.answer=bad;
      var rejected=interpreter.interpret(employee,question,fresh);
      assertEquals("employee.identity",rejected.steps().getFirst().capability());
      assertEquals("conversation.clarify",rejected.steps().getLast().capability());
    }
    provider.answer=plan;
    var named=new TurnIntent.Context("","",List.of(),List.of(new TurnIntent.Mention("CUSTOMER","子虚")));
    assertEquals("conversation.clarify",interpreter.interpret(employee,question.replace("同名","子虚"),named).steps().getLast().capability());
    provider.answer=plan.replace("\"subject\":\"柏舟\"","\"subject\":\"\"");
    var hit=new TurnIntent.Context("","",List.of(),List.of(new TurnIntent.Mention("EMPLOYEE","柏舟")));
    assertEquals("柏舟",interpreter.interpret(employee,question,hit).steps().getLast().subject());
    provider.answer="""
        {"steps":[{"endPart":1,"capability":"resource.customer","subjectFrom":2},
          {"endPart":2,"capability":"employee.identity","subject":"柏舟"}]}
        """;
    var forward=interpreter.interpret(employee,"先看那个客户；再查柏舟的员工身份。",fresh);
    assertEquals(List.of("conversation.clarify","employee.identity"),forward.steps().stream().map(TurnIntent.Step::capability).toList());
  }

  @Test void actionMayUseAVerifiedPriorContractButCannotDiscardFilters() {
    String question="选出公司最后签署的合同；给它关联项目。";
    var plan="""
        {"steps":[{"endPart":1,"capability":"contract.latest_signed","scope":"COMPANY","subject":"","projection":[],"conditions":[]},
          {"endPart":2,"capability":"action.contract_project","selection":{"scope":"PREVIOUS","order":"VERIFIED_PREVIOUS","periodText":""},
           "projection":{"price":false,"profit":""},"conditions":[],"subject":""}]}
        """;
    provider.answer=plan;
    var action=interpreter.interpret(employee,question,fresh).steps().getLast();
    assertEquals("action.contract_project",action.capability());
    assertEquals(new TurnIntent.Binding(TurnIntent.BindingUse.CONTRACT_SOURCE,1),action.binding());
    provider.answer=plan.replace("\"selection\":{\"scope\":\"PREVIOUS\",\"order\":\"VERIFIED_PREVIOUS\",\"periodText\":\"\"}","\"sourceStep\":1");
    assertEquals(action.binding(),interpreter.interpret(employee,question,fresh).steps().getLast().binding());
    for (String bad:List.of(plan.replace("PREVIOUS\",\"order","COMPANY\",\"order"),
        plan.replace("\"periodText\":\"\"","\"periodText\":\"2021年\""),plan.replace("\"price\":false","\"price\":true"),
        plan.replace("\"conditions\":[],\"subject\":\"\"","\"conditions\":[\"项目\"],\"subject\":\"\""),
        plan.replace("\"subject\":\"\"}]}","\"sourceStep\":2,\"subject\":\"\"}]}"))) {
      provider.answer=bad;
      var rejected=interpreter.interpret(employee,question,fresh);
      assertEquals("contract.latest_signed",rejected.steps().getFirst().capability());
      assertFalse(rejected.steps().getLast().capability().equals("action.contract_project"));
    }
    provider.answer="""
        {"capability":"action.contract_project","scope":"PREVIOUS","subject":"","projection":[],"conditions":[]}
        """;
    assertThrows(TurnIntent.InvalidProposal.class,()->interpreter.interpret(employee,"关联这个合同",fresh));
    var previous=new TurnIntent.Context("contract.latest_signed","",List.of("CONTRACT_REGISTER_QUERY"));
    assertEquals(new TurnIntent.Binding(TurnIntent.BindingUse.CONTRACT_SOURCE,0),
        interpreter.interpret(employee,"关联这个合同",previous).binding());
    provider.answer="{\"capability\":\"action.contract_project\",\"subject\":\"这份合同\"}";
    assertEquals(new TurnIntent.Binding(TurnIntent.BindingUse.CONTRACT_SOURCE,0),
        interpreter.interpret(employee,"为这份合同关联项目",previous).binding());
    provider.answer="{\"capability\":\"action.contract_project\",\"subject\":\"ALT-508\"}";
    assertThrows(TurnIntent.InvalidProposal.class,()->interpreter.interpret(employee,"为 ALT-508 关联项目",previous));
    provider.answer="""
        {"capability":"employee.count","scope":"","selection":{},"subject":"","projection":[],"conditions":[]}
        """;
    assertEquals("employee.count",interpreter.interpret(employee,"本司共几位同事",fresh).capability());
  }

  @Test void aReadSelectorEchoCanOnlyIdentifyOneAlreadyValidatedContractWithIdenticalConstraints() {
    String query="在鹤岭材料2023年签订的合同里取最近一份；请把它交给项目关联流程。";
    var steps=json.createObjectNode().putArray("steps");
    var read=steps.addObject().put("capability","contract.latest_signed").put("endPart",1)
        .put("scope","CUSTOMER").put("subject","鹤岭材料");
    read.putArray("conditions").add("2023年签订"); read.putArray("projection").add("PRICE");
    var action=read.deepCopy().put("capability","action.contract_project").put("endPart",2);
    steps.add(action);
    var envelope=json.createObjectNode().set("steps",steps);
    provider.answer=envelope.toString();
    var valid=interpreter.interpret(employee,query,fresh);
    assertEquals(new TurnIntent.Binding(TurnIntent.BindingUse.CONTRACT_SOURCE,1),valid.steps().getLast().binding());
    assertEquals("2023",valid.steps().getFirst().contractSelection().query().period());
    assertEquals(1,provider.calls);

    var changes=new java.util.ArrayList<tools.jackson.databind.node.ObjectNode>();
    changes.add(action.deepCopy().put("subject","不同客户"));
    changes.add(action.deepCopy().put("scope","COMPANY"));
    changes.add(action.deepCopy().put("sourceStep",2));
    var period=action.deepCopy(); period.putArray("conditions").add("2024年签订"); changes.add(period);
    var removed=action.deepCopy(); removed.remove("conditions"); changes.add(removed);
    var added=action.deepCopy(); added.withArray("conditions").add("已回款"); changes.add(added);
    var fields=action.deepCopy(); fields.putArray("projection").add("PROFIT"); changes.add(fields);
    var order=action.deepCopy(); order.remove("scope"); order.putObject("selection").put("scope","CUSTOMER").put("order","AMOUNT_DESC"); changes.add(order);
    for (var changed:changes) {
      steps.set(1,changed); provider.answer=envelope.toString();
      var rejected=interpreter.interpret(employee,query,fresh);
      assertEquals("contract.latest_signed",rejected.steps().getFirst().capability());
      assertEquals("conversation.clarify",rejected.steps().getLast().capability());
    }
    steps.set(1,action);
    provider.answer=envelope.toString();
    var changedTarget=new TurnIntent.Context("","",List.of(),List.of(new TurnIntent.Mention("CONTRACT","墨云合同")));
    assertEquals("conversation.clarify",interpreter.interpret(employee,query.replace("把它","把墨云合同"),changedTarget).steps().getLast().capability());
    steps.insert(1,read.deepCopy().put("endPart",2)); steps.get(2).asObject().put("endPart",3);
    provider.answer=envelope.toString();
    assertEquals("conversation.clarify",interpreter.interpret(employee,query.replace("；","；"+query.substring(0,query.indexOf("；")+1)),fresh)
        .steps().getLast().capability());
  }

  @Test void repairBindsOnlyTheChosenCardAndValidatesTheFullSingleOperationSpan() {
    String query="确定本司按签订日最晚的一单并取登记价；给它准备项目关联卡。";
    var first="""
        {"steps":[{"endPart":1,"capability":"contract.latest_signed","subject":"","scope":"COMPANY","conditions":[],"projection":["PRICE"]},
          {"endPart":2,"capability":"action.contract_project","scope":"CUSTOMER","subject":"","conditions":[]}]}
        """;
    provider.script=List.of(first,"{\"endPart\":1,\"capability\":\"action.contract_project\",\"sourceStep\":1}");
    var result=interpreter.interpret(employee,query,fresh);
    assertEquals(List.of("contract.latest_signed","action.contract_project"),result.steps().stream().map(TurnIntent.Step::capability).toList());
    assertTrue(result.steps().getFirst().contractSelection().query().price());
    assertEquals(new TurnIntent.Binding(TurnIntent.BindingUse.CONTRACT_SOURCE,1),result.steps().getLast().binding());
    var input=json.readTree(provider.request.path("messages").get(1).path("content").asString());
    assertEquals("contract.latest_signed",input.path("earlierSteps").get(0).path("capability").asString());
    assertEquals(json.readTree("[\"action.contract_project\"]"),input.path("proposedCapabilities"));
    assertFalse(provider.request.path("messages").get(0).path("content").asString().contains("employee.count"));
    int before=provider.calls;
    provider.script=List.of();
    provider.answer="{\"capability\":\"action.contract_project\",\"clause\":\"给它准备项目关联卡。\"}";
    assertEquals("action.contract_project",interpreter.interpret(employee,"给它准备项目关联卡。",fresh).capability());
    assertEquals(before+1,provider.calls);
    for (String bad:List.of("{\"capability\":\"action.contract_project\",\"endPart\":1}",
        "{\"capability\":\"action.contract_project\",\"clause\":\"给它准备卡。\"}",
        "{\"capability\":\"action.contract_project\",\"sourceStep\":1}")) {
      provider.answer=bad;
      assertThrows(TurnIntent.InvalidProposal.class,()->interpreter.interpret(employee,"给它准备卡，再关联项目。",fresh));
    }
  }

  @Test void rejectedCardDiagnosticsExposeOnlyProtocolKeysAndFiniteEnums() {
    var logger=(Logger)LoggerFactory.getLogger(WorkstationIntentInterpreter.class);
    var log=new ListAppender<ILoggingEvent>();
    log.start(); logger.addAppender(log);
    try {
      provider.answer="""
          {"capability":"action.contract_project","selection":{"scope":"PRIVATE_VALUE","order":"PRIVATE_ORDER"},
           "PRIVATE_KEY":"PRIVATE_CONTENT","conditions":[]}
          """;
      assertThrows(TurnIntent.InvalidProposal.class,()->interpreter.interpret(employee,"给它预备一张项目办理卡。",fresh));
      var rows=log.list.stream().map(ILoggingEvent::getFormattedMessage).filter(s->s.startsWith("MAILUO_INTENT_MODEL ")).toList();
      assertEquals(2,rows.size());
      for (var row:rows) {
        assertFalse(row.contains("PRIVATE_"));
        var shape=json.readTree(row.substring("MAILUO_INTENT_MODEL ".length())).path("rejectedShapes").get(0);
        assertEquals("other",shape.path("scope").asString());
        assertEquals("other",shape.path("order").asString());
        assertEquals(1,shape.path("otherKeyCount").asInt());
        assertEquals("empty_array",shape.path("fields").path("conditions").asString());
      }
    } finally { logger.detachAppender(log); log.stop(); }
  }

  @Test void oneFullyCoveredWrappedOperationCanProjectOnlyTheColumnsItRequests() {
    String prompt="以本单位签字落笔时间倒排取头一张，看看价。";
    String full="""
        {"steps":[{"endPart":2,"capability":"contract.latest_signed","subject":"","conditions":[],
         "selection":{"scope":"COMPANY","scopeText":"本单位","order":"SIGNED_ON_DESC","orderText":"签字落笔时间倒排","periodText":""},
         "projection":{"price":"价"}}]}
        """;
    provider.answer=full;
    var result=interpreter.interpret(employee,prompt,fresh);
    assertEquals("contract.latest_signed",result.capability());
    assertTrue(result.contractSelection().query().price()); assertFalse(result.contractSelection().query().profit());
    for (String invalid:List.of(full.replace("\"endPart\":2","\"endPart\":1"),full.replace("\"price\":","\"buyer\":"))) {
      provider.answer=invalid;
      assertThrows(TurnIntent.InvalidProposal.class,()->interpreter.interpret(employee,prompt,fresh));
    }
  }

  @Test void adjacentFieldsOfTheSameContractBecomeOneAuthorizedReadAndLaterReferencesKeepTheirSource() {
    String first="报出制程部负责人；", second="按本司签署时间取最近合同的金额；", third="再列出其登记编号与标题；", last="跟着核实签约方的客户类型。";
    String template="""
        {"steps":[{"endPart":1,"capability":"department.manager","subject":"制程部"},
          {"endPart":2,"capability":"contract.latest_signed","scope":"COMPANY","subject":"","conditions":[],"projection":["PRICE"]},
          {"endPart":3,"capability":"contract.latest_signed","scope":"COMPANY","subject":"","conditions":[],"projection":["CONTRACT_NUMBER","NAME"]},
          {"endPart":4,"capability":"resource.customer","subject":"","customerOfContractStep":3,"projection":"CUSTOMER_IDENTITY"}]}
        """;
    provider.answer=template;
    var logger=(Logger)LoggerFactory.getLogger(WorkstationIntentInterpreter.class);
    var captured=new ListAppender<ILoggingEvent>(); captured.start(); logger.addAppender(captured);
    try {
      var plan=interpreter.interpret(employee,first+second+third+last,fresh);
      assertEquals(List.of("department.manager","contract.latest_signed","resource.customer"),plan.steps().stream().map(TurnIntent.Step::capability).toList());
      var selected=plan.steps().get(1);
      assertEquals(second+third,selected.clause());
      assertTrue(selected.columns().price()); assertFalse(selected.columns().profit());
      assertEquals(new TurnIntent.Binding(TurnIntent.BindingUse.CUSTOMER_OF_CONTRACT,2),plan.steps().getLast().binding());
      assertEquals(1,provider.calls);
      var row=captured.list.stream().map(ILoggingEvent::getFormattedMessage).filter(s->s.startsWith("MAILUO_INTENT_MODEL ")).findFirst().orElseThrow();
      var trace=json.readTree(row.substring("MAILUO_INTENT_MODEL ".length()));
      assertEquals(4,trace.path("steps").size());
      assertEquals(json.readTree("[1,2,2,3]"),trace.path("rawToNormalized"));
      assertEquals(json.readTree("[\"department.manager\",\"contract.latest_signed\",\"resource.customer\"]"),trace.path("normalizedSteps"));
      assertEquals(first.length(),trace.path("normalizedClauseSpans").get(1).path("start").asInt());
      assertEquals(first.length()+second.length()+third.length(),trace.path("normalizedClauseSpans").get(1).path("end").asInt());
    } finally { logger.detachAppender(captured); captured.stop(); }
    provider.answer=template.replace("\"CONTRACT_NUMBER\",\"NAME\"","\"UNREGISTERED_FIELD\"");
    var unknown=interpreter.interpret(employee,first+second+third+last,fresh);
    assertEquals(4,unknown.steps().size());
    assertEquals("conversation.clarify",unknown.steps().get(2).capability());
    provider.calls=0;
    var initial=json.readTree(template.replace("\"CONTRACT_NUMBER\",\"NAME\"","\"UNREGISTERED_FIELD\""));
    initial.path("steps").asArray().remove(3);
    provider.script=List.of(initial.toString(),
        "{\"capability\":\"contract.latest_signed\",\"scope\":\"COMPANY\",\"subject\":\"\",\"projection\":[\"TITLE\"],\"conditions\":[]}");
    var corrected=interpreter.interpret(employee,first+second+third,fresh);
    assertEquals(second+third,corrected.steps().get(1).clause());
    assertEquals(2,corrected.steps().size());
    assertEquals(2,provider.calls);
  }

  @Test void bindingCannotDropAnotherIndependentProposedOperation() {
    String prompt="用签字日倒排拿第一页，给出其价款；并为它办理项目关联。";
    String incomplete="""
        {"steps":[{"endPart":2,"capability":"contract.latest_signed","subject":""},
          {"endPart":3,"capability":"action.contract_project","subject":""}]}
        """;
    String dropped="""
        {"capability":"contract.latest_signed","subject":"","conditions":[],
         "selection":{"scope":"COMPANY","scopeText":"","order":"SIGNED_ON_DESC","orderText":"签字日倒排"},
         "projection":{"price":"价款"}}
        """;
    provider.script=List.of(incomplete,dropped);
    var recovered=interpreter.interpret(employee,prompt,fresh);
    assertEquals(List.of("contract.latest_signed","action.contract_project"),recovered.steps().stream().map(TurnIntent.Step::capability).toList());
    assertTrue(recovered.steps().getFirst().contractSelection().query().price());
    var sent=json.readTree(provider.request.path("messages").get(1).path("content").asString());
    assertEquals(recovered.steps().getFirst().clause(),sent.path("prompt").asString());
    assertEquals(json.readTree("[\"contract.latest_signed\"]"),sent.path("proposedCapabilities"));
    assertFalse(sent.has("promptParts"));
  }

  @Test void retainsLiteralSubjectEvenWhenTheNameContainsQuotes() {
    provider.answer = json.writeValueAsString(Map.of("capability", "resource.customer", "subject", "安\"和"));
    assertEquals(new TurnIntent.Decision("resource.customer", "安\"和"),
        interpreter.interpret(employee, "安\"和这家客户最近怎样？", fresh));
  }

  @Test void onlySpecializedContractChatsMaySelectTheirCurrentScene() {
    provider.answer = "{\"capability\":\"scene.current\",\"subject\":\"\"}";
    assertThrows(TurnIntent.Unavailable.class, () -> interpreter.interpret(employee, "这个草稿的付款条件呢", fresh));
    for (String scene : List.of("CONTRACT_INTAKE", "CONTRACT_FOLLOW_UP")) {
      assertEquals(new TurnIntent.Decision("scene.current", ""), interpreter.interpret(employee,
          "这份合同约定何时付款",new TurnIntent.Context(null, null, List.of(scene))));
    }
  }

  @Test void neverCallsAnUnauthorizedModelOrRetriesAroundAnExhaustedQuota() {
    assertEquals(TurnIntent.Failure.NOT_AUTHORIZED,assertThrows(TurnIntent.Unavailable.class,
        () -> interpreter.interpret(new Actor("other"), "现在有多少位同事？", fresh)).reason());
    assertNull(store.reservedFor);
    store.quotaExhausted = true;
    assertEquals(TurnIntent.Failure.DAILY_QUOTA,assertThrows(TurnIntent.Unavailable.class,
        () -> interpreter.interpret(employee, "现在有多少位同事？", fresh)).reason());
    assertEquals(0, provider.calls);
  }

  @Test void distinguishesMissingRouteFromUpstreamFailureWithoutPublishingProviderErrors() {
    store.noRoute=true;
    assertEquals(TurnIntent.Failure.NO_DEFAULT,assertThrows(TurnIntent.Unavailable.class,
        () -> interpreter.interpret(employee,"请查当前员工人数",fresh)).reason());
    store.noRoute=false;
    provider.failed=true;
    var error=assertThrows(TurnIntent.Unavailable.class,() -> interpreter.interpret(employee,"请查当前员工人数",fresh));
    assertEquals(TurnIntent.Failure.UNAVAILABLE,error.reason());
    assertFalse(error.publicMessage().contains("provider-internal-detail"));
    assertEquals(1,provider.calls);
  }

  @ParameterizedTest
  @ValueSource(strings = {
      "这里是查询结果", "[]", "null", "{}", "{\"capability\":\"resource.contract\"}",
      "{\"capability\":\"employee.count\",\"subject\":null}", "{\"capability\":\"employee.count\",\"subject\":123}",
      "{\"capability\":\"employee.count\",\"subject\":\"\",\"answer\":24}",
      "{\"capability\":\"employee.count\",\"capability\":\"employee.roster\",\"subject\":\"\"}",
      "{\"capability\":\"employee.count\",\"subject\":\"\"} {}",
      "{\"capability\":\"business.private\",\"subject\":\"\"}",
      "{\"capability\":\"department.manager\",\"subject\":\"编造的部门\"}",
      "{\"capability\":\"resource.project\",\"subject\":\"不存在的项目名称\"}"
  })
  void rejectsMalformedDecisionsUnknownCapabilitiesAndInventedSubjects(String answer) {
    provider.answer = answer;
    assertThrows(TurnIntent.Unavailable.class, () -> interpreter.interpret(employee, "研发部谁负责？", fresh));
    assertEquals(2, provider.calls);
  }

  @Test void preservesPopulationAndUnsupportedConditionsInModelProposals() {
    provider.answer = """
        {"capability":"employee.count","subject":"品检部"}
        """;
    assertEquals(new TurnIntent.Decision("department.count", "品检部"),
        interpreter.interpret(employee, "人数只取品检部的", fresh));
    provider.answer = """
        {"capability":"department.count","subject":"品检部","conditions":["骑车通勤"]}
        """;
    assertEquals(new TurnIntent.Decision("conversation.unsupported", ""),
        interpreter.interpret(employee, "品检部里骑车通勤的有几位", fresh));
    assertThrows(TurnIntent.Unavailable.class, () -> interpreter.interpret(employee, "品检部里有几位", fresh));
  }

  @Test void ignoresUnusedArgumentsWithoutExposingThemToAnExecutor() {
    provider.answer = "{\"capability\":\"employee.count\",\"subject\":\"咱单位有几位\"}";
    assertEquals(new TurnIntent.Decision("employee.count", ""), interpreter.interpret(employee, "咱单位有几位？", fresh));
  }
  @Test void rejectsClippedCompletionsAndOversizeInput() {
    provider.finishReason = "length";
    assertThrows(TurnIntent.Unavailable.class, () -> interpreter.interpret(employee, "列一下同事", fresh));
    assertThrows(TurnIntent.Unavailable.class, () -> interpreter.interpret(employee, "甲".repeat(16001), fresh));
    assertEquals(2, provider.calls);
  }

  @Test void timeoutInterruptsInferenceAndLeavesTheMeteringOutcomeWithTheGateway() throws InterruptedException {
    provider.waitUntilCancelled = true;
    var bounded = new WorkstationIntentInterpreter(gateway, Duration.ofMillis(500));
    assertEquals(TurnIntent.Failure.TIMEOUT,assertThrows(TurnIntent.Unavailable.class,
        () -> bounded.interpret(employee, "谁负责研发部？", fresh)).reason());
    assertTrue(store.finished.await(2, TimeUnit.SECONDS));
    assertEquals("UNKNOWN", store.state);
    assertEquals("INTERRUPTED", store.error);
    assertEquals(1, provider.calls);
  }

  private class Store implements ModelStore {
    final CountDownLatch finished = new CountDownLatch(1);
    boolean quotaExhausted, noRoute;
    String reservedFor;
    String state;
    String error;
    @Override public List<ModelRoute> routes() { return noRoute ? List.of() : List.of(route); }
    @Override public List<Allowance> allowances(String person) {
      return employee.employeeId().equals(person) ? List.of(new Allowance(person, route.id(), 100000, true)) : List.of();
    }
    @Override public UUID reserve(String person, ModelRoute selected, long tokens, boolean admin) {
      assertEquals(route, selected);
      assertFalse(admin);
      if (quotaExhausted) throw new ModelExecution.Blocked(ModelExecution.Block.DAILY_QUOTA,"超出额度");
      reservedFor = person;
      return UUID.randomUUID();
    }
    @Override public void finish(UUID call, long input, long output, boolean reported, String state,
                                 String error, ModelRoute route) {
      this.state = state;
      this.error = error;
      finished.countDown();
    }
    @Override public void save(ModelRoute route) { throw new AssertionError(); }
    @Override public void allow(Allowance allowance) { throw new AssertionError(); }
    @Override public List<Map<String,Object>> usage(String person, int days) { throw new AssertionError(); }
  }

  private class Provider implements ModelProvider {
    int calls;
    JsonNode request;
    String answer = "{\"capability\":\"employee.roster\",\"subject\":\"\"}";
    String finishReason = "stop";
    boolean waitUntilCancelled;
    boolean failed;
    List<String> script = List.of();
    List<Long> delays = List.of();
    @Override public List<Model> list(ModelCatalog.Provider provider, String key) { throw new AssertionError(); }
    @Override public JsonNode complete(ModelRoute route, JsonNode request) throws InterruptedException {
      calls++;
      if (failed) throw new IllegalStateException("provider-internal-detail");
      this.request = request;
      if (waitUntilCancelled) new CountDownLatch(1).await();
      if (calls <= delays.size()) Thread.sleep(delays.get(calls - 1));
      var response = json.createObjectNode();
      response.putArray("choices").addObject().put("finish_reason", finishReason)
          .putObject("message").put("content", calls <= script.size() ? script.get(calls-1) : answer);
      return response;
    }
  }
}
