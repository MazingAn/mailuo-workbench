package mailuo.workbench.ai.conversation.application;

import static org.junit.jupiter.api.Assertions.*;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import mailuo.workbench.ai.conversation.api.ResourceContext.*;
import mailuo.workbench.ai.conversation.application.TurnIntent.Capability;
import mailuo.workbench.ai.conversation.domain.AgentConversation.Turn;
import mailuo.workbench.platform.identity.api.Actor;
import org.junit.jupiter.api.Test;

class TurnPlannerTests {
  @Test void modelDecisionControlsEvenExactAliasesAndFailureCannotExecuteTheLocalHandler() {
    var definition = new BusinessCapabilities.Definition("task.my_open","待办","读本人待办",false,List.of(),List.of(),
        BusinessCapabilities.Mode.READ,List.of("我的待办"));
    var reads = new java.util.concurrent.atomic.AtomicInteger();
    var registration = new BusinessCapabilities.Registration(definition, request -> {
      reads.incrementAndGet();
      return BusinessCapabilities.Result.read("待收货",List.of());
    });
    var model = new TurnIntent.Interpreter() {
      public TurnIntent.Decision interpret(Actor a,String q,TurnIntent.Context ctx) { throw new AssertionError(); }
      public TurnIntent.Decision interpret(Actor a,String q,TurnIntent.Context ctx,TurnIntent.Exchange exchange) {
        calls++;
        if (next == null) throw new TurnIntent.Unavailable(TurnIntent.Failure.DAILY_QUOTA);
        return next;
      }
    };
    var desktop = new TurnPlanner(new PrepareTurn(null),model,null,resources,new FinalizeTurn(null,null,null,resources),
        null,null,new BusinessCapabilities(List.of(() -> List.of(registration)))).withDesktopInference(request -> fail());
    for (var prompt : List.of("我有哪些待办","市场部谁负责","我们公司有多少人","请翻译：“市场部谁负责”","写一段开场白")) {
      assertEquals(TurnPlanner.Mode.HARNESS,desktop.plan(actor,prompt,List.of(),null,true).mode(),prompt);
    }
    assertEquals(5,calls);
    assertEquals(0,reads.get());
    next = new TurnIntent.Decision(definition.id(),"",List.of(),null,definition);
    assertEquals("待收货",desktop.plan(actor,"我有哪些待办",List.of(),null,true).candidate().text());
    assertEquals(TurnPlanner.Mode.HARNESS,desktop.plan(actor,"请翻译：“我有哪些待办”",List.of(),null,true).mode());
    next = null;
    assertEquals(TurnIntent.Failure.DAILY_QUOTA,assertThrows(TurnIntent.Unavailable.class,
        () -> desktop.plan(actor,"我有哪些待办，市场部谁负责",List.of(),null,true)).reason());
    assertEquals(8,calls);
    assertEquals(1,reads.get());
  }

  @Test void unresolvedTypedReadKeepsItsOperationAndAsksForTheInputEntity() {
    var definition = new BusinessCapabilities.Definition("lab.by_worker","实验室","从员工查询设备",true,
        List.of(),List.of(),BusinessCapabilities.Mode.READ,List.of(),List.of("EMPLOYEE"));
    var catalog = new BusinessCapabilities(List.of(() -> List.of(new BusinessCapabilities.Registration(definition,
        request -> { throw new AssertionError("输入员工还没有绑定"); }))));
    var target = new TurnIntent.Target(TurnIntent.TargetSource.PREVIOUS,"EMPLOYEE");
    var decision = new TurnIntent.Decision(definition.id(),"",List.of(),null,definition,null,null,null,null,target);
    var route = new TurnPlanner(new PrepareTurn(null),(reader,q,ctx)->decision,null,resources,
        new FinalizeTurn(null,null,null,resources),null,null,catalog).plan(actor,"调出他负责的设备。",List.of(),null,true);
    assertEquals(definition.id(),route.operation());
    assertEquals(definition.id(),route.candidate().awaitingCapability());
    assertEquals(BusinessCapabilities.Status.NEEDS_INPUT,route.outcome());
    assertTrue(route.candidate().text().contains("员工姓名或编号"));
  }

  private final Actor actor = new Actor("qa");
  private int calls;
  private TurnIntent.Decision next = new TurnIntent.Decision("conversation.general", "");
  private TurnIntent.Context seen;
  private final ResourceContexts resources = new ResourceContexts(List.of(), Clock.systemUTC());
  private final TurnPlanner planner = new TurnPlanner(new PrepareTurn(null), (a, question, context) -> {
    calls++;
    seen = context;
    if (next == null) throw new TurnIntent.Unavailable();
    return next;
  }, (a, kind, subject) -> { throw new TurnIntent.Clarify("请提供项目全名。"); }, resources, null);

  @Test void spokenLatestContractSelectsOnceAndKeepsFallbackPriceOnTheSameRecord() {
    var planner = new TurnPlanner(new PrepareTurn(null), (a, prompt, context) -> { throw new AssertionError("不应请求模型"); },
        null, resources, null, (a, query) -> {
          assertEquals(new ContractRegisterQuestion(true, true), query);
          return new Summary(new Label(new Ref(ContractRegisterQuestion.SOURCE, "proof"), "合同台账", "", List.of(), 1), "已查台账");
        });
    var route = planner.plan(actor, "你跟我说一下，我们公司最近的合同是哪一份，盈利了多少？如果你说出来盈利嘛，合同的价格说出来也行。", List.of(), null, true);
    assertEquals(Capability.LATEST_CONTRACT, route.capability());
    assertEquals(List.of(new Ref(ContractRegisterQuestion.SOURCE, "proof")), route.candidate().sources());
    assertEquals(TurnPlanner.Strategy.LOCAL, route.strategy());
  }

  @Test void latestSelectionDoesNotDropScopeOrTurnAQuotedQuestionIntoARead() {
    for (var query : List.of("我们公司和星辰公司最近签的合同多少钱", "最近更新的合同是哪份", "研发部最近的合同",
        "最近签的两份合同", "最近合同的价格改成20万", "请翻译：最近合同的金额是多少"))
      assertNull(ContractRegisterQuestion.local(query), query);
    assertNull(ContractRegisterQuestion.interpreted("和星辰公司最近签的合同多少钱", new ContractRegisterQuestion(true, false)));
    assertNull(ContractRegisterQuestion.continuation("去年客户的价格呢"));
    assertEquals(new ContractRegisterQuestion(true, false), ContractRegisterQuestion.continuation("那它的价格呢？"));
    assertEquals(new ContractRegisterQuestion(false, true), ContractRegisterQuestion.local("最近签订的合同赚了多少？"));
  }

  @Test void calendarFilterStaysTiedToSigningAndSurvivesEvidenceSerialization() {
    var query = ContractRegisterQuestion.local("只看2021年6月签订的合同，最近签的是哪份？请报价格。");
    assertEquals("2021-06", query.period());
    assertEquals(java.time.LocalDate.parse("2021-06-01"), query.fromInclusive());
    assertEquals(java.time.LocalDate.parse("2021-06-30"), query.throughInclusive());
    assertEquals(query, ContractRegisterQuestion.fromKey(query.key()));
    assertEquals(new ContractRegisterQuestion(false, false), ContractRegisterQuestion.fromKey("header"));
    assertNull(ContractRegisterQuestion.fromKey("header/2025-00"));
    assertTrue(ContractRegisterQuestion.supportedCondition("只看2025年签订的合同，最近签的是哪份？", "2025年签订"));
    for (var question : List.of("最近的合同是2025年签的吗", "在2025年以前签的最近合同是哪份",
        "2025年至2026年最近签的合同", "只看2025年开票的合同，最近签的是哪份？", "只看2025年2月8号最近签的合同"))
      assertNull(ContractRegisterQuestion.interpreted(question, new ContractRegisterQuestion(true, false)), question);
  }

  @Test void semanticCustomerScopeNeverFallsBackToAnUnfilteredRegister() {
    var queries = new java.util.ArrayList<ContractRegisterQuestion>();
    ContractRegisterQuestion.Answers answers = (a, query) -> {
      queries.add(query);
      return new Summary(new Label(new Ref(ContractRegisterQuestion.SOURCE, query.key() + "#selection#answer"), "合同台账", "", List.of(), 1), "限定查询");
    };
    ContractCustomer.Directory directory = new ContractCustomer.Directory() {
      public List<ContractCustomer.Identity> exact(Actor a, String name) { return List.of(); }
      public ContractCustomer.Identity visible(Actor a, String id) {
        if (id.equals("hidden")) throw new AgentConversations.Missing();
        return new ContractCustomer.Identity(id, "合成候选", id);
      }
    };
    var planner = new TurnPlanner(new PrepareTurn(null), (a, prompt, context) ->
        new TurnIntent.Decision("contract.latest_signed", "顾某", List.of(), new ContractRegisterQuestion(true, false)),
        null, resources, null, answers, directory);
    var route = planner.plan(actor, "跟顾某刚签的那份合同总价是多少？", List.of(), null, true);
    assertEquals(TurnPlanner.Mode.GROUND, route.mode());
    assertTrue(queries.isEmpty());
    var lookup = route.lookup();
    var first = new ContractCustomer.Suggestion("first", "NEAR_PHONETIC");
    var second = new ContractCustomer.Suggestion("second", "HOMOPHONE");
    assertTrue(planner.matchCustomer(actor, lookup, List.of(first, second), true, false).candidate().text().contains("多个"));
    assertTrue(planner.matchCustomer(actor, lookup, List.of(new ContractCustomer.Suggestion("hidden","EXACT")), true, false)
        .candidate().text().contains("没有找到"));
    assertTrue(queries.isEmpty());
    assertEquals(TurnPlanner.Mode.PUBLISH, planner.matchCustomer(actor, lookup, List.of(first), true, false).mode());
    var verified = queries.getFirst();
    assertEquals("first", verified.customer().id());
    assertEquals("顾某", verified.customer().spelling());
    assertEquals(verified, ContractRegisterQuestion.fromKey(verified.key()));
    assertEquals(verified.withProjects(), ContractRegisterQuestion.fromKey(verified.withProjects().key()));
  }

  @Test void boundCustomerAndSigningOrderSelectOneRecordWithoutAModel() {
    var sign = "关于石溪最近签的是哪份合同，多少钱？";
    var query = ContractRegisterQuestion.selectionForMention(sign, "石溪");
    assertNotNull(query);
    assertTrue(query.price());
    assertTrue(ContractRegisterQuestion.selectionForMention("先看名称和总价；请查与石溪签订时间最晚的合同。", "石溪").price());
    assertTrue(ContractRegisterQuestion.selectionForMention("看编号与金额然后查和石溪最近签的合同", "石溪").price());
    assertNull(ContractRegisterQuestion.selectionForMention("跟石溪和新桥最近签的合同叫什么？", "石溪"));
    assertNull(ContractRegisterQuestion.selectionForMention("关于石溪科技最近签的合同多少钱？", "石溪"));
    assertNull(ContractRegisterQuestion.selectionForMention("排除石溪最近签的合同，多少钱？", "石溪"));
    assertNull(ContractRegisterQuestion.selectionForMention("关于石溪最近签的合同，请发给财务。", "石溪"));
    assertTrue(ContractRegisterQuestion.projectFollowup("承接上份合同的项目到哪一步了？请把项目名和阶段列出来。"));
    assertFalse(ContractRegisterQuestion.projectFollowup("把这份合同关联到新项目，再把项目名告诉我。"));
    assertFalse(ContractRegisterQuestion.projectFollowup("把这份合同关联到新项目"));
    assertFalse(ContractRegisterQuestion.projectFollowup("这份合同适合挂在哪个项目？"));
    assertTrue(ContractRegisterQuestion.projectFollowup("这份协议对应的项目进展怎样？"));
  }

  @Test void typedContractSelectionCarriesValidatedArgumentsDirectlyToTheLedger() {
    String clause="请用落款先后倒排，给出最靠近今天那张的账面价。";
    var columns=new ContractRegisterQuestion(true,false);
    var typed=new TurnIntent.ContractSelection(TurnIntent.ContractScope.COMPANY,columns,"","落款先后倒排");
    var decision=new TurnIntent.Decision("contract.latest_signed","",List.of(),columns,null,null,typed);
    var calls=new java.util.concurrent.atomic.AtomicInteger();
    var router=new TurnPlanner(new PrepareTurn(null),(a,p,c)->decision,null,resources,null,(a,q)->{
      assertEquals(columns,q);
      calls.incrementAndGet();
      return new Summary(new Label(new Ref(ContractRegisterQuestion.SOURCE,"qa-proof"),"台账","",List.of(),1),"以登记记录核对价款。");
    });
    assertNull(ContractRegisterQuestion.local(clause));
    var route=router.plan(actor,clause,List.of(),null,true);
    assertEquals("以登记记录核对价款。",route.candidate().text());
    assertEquals(1,calls.get());
    assertFalse(ContractRegisterQuestion.acceptsSemanticOrder("按金额排列","按金额排列，取第一项。","",columns));
    assertFalse(ContractRegisterQuestion.acceptsSemanticOrder("签字日","在2025年签字日较晚的一份","",columns));
  }

  @Test void interpretedRosterChecksThePopulationEvenWhenTheEmployerScopeIsExplicit() {
    var decision=new TurnIntent.Decision("employee.count","",List.of(),null,null,null,null,null,
        TurnIntent.RecordProjection.CURRENT_EMPLOYER);
    var plan=new TurnPlanner(new PrepareTurn(null),(a,q,c)->decision,null,resources,null);
    String formal="报送材料需要引用公司现有在职人数，这项数字是多少？";
    var own=plan.plan(actor,formal,List.of(),null,true);
    assertEquals(DirectoryQuestion.Kind.OWN_COMPANY_COUNT,own.candidate().directory().kind());
    var implicit = new TurnPlanner(new PrepareTurn(null),(a,q,c)->new TurnIntent.Decision("employee.count",""),null,resources,null);
    assertEquals(DirectoryQuestion.Kind.OWN_COMPANY_COUNT,implicit.plan(actor,formal,List.of(),null,true).candidate().directory().kind());
    assertNull(implicit.plan(actor,"材料里有本公司去年在职人数吗？",List.of(),null,true).candidate().directory());
    var scoped=plan.plan(actor,"请为报告列出供应商公司的在职员工总数",List.of(),null,true);
    assertNull(scoped.candidate().directory());
  }

  @Test void structuredCustomerIdentityIsPublishedVerbatimAndNarrativeRequestsKeepTheAnalysisRoute() {
    var customer=new Ref("CUSTOMER","c-42");
    var label=new Label(customer,"季岑","C-42",List.of(),1);
    var canonical=new Summary(label,"客户标准名称：季岑\n归口单位：澄河水务（东区）");
    var scoped=new ResourceContexts(List.of(new mailuo.workbench.ai.conversation.port.out.ResourceProvider() {
      public String kind(){return "CUSTOMER";}
      public List<Label> search(Actor a,String q,int n){return List.of();}
      public Summary resolve(Actor a,String id){return new Summary(label,"客户摘要");}
      public java.util.Optional<Summary> field(Actor a,String id,mailuo.workbench.ai.conversation.api.RecordField field) {
        assertEquals(mailuo.workbench.ai.conversation.api.RecordField.CUSTOMER_IDENTITY,field);
        return java.util.Optional.of(canonical);
      }
    }),Clock.systemUTC());
    var countReader=new TurnPlanner(new PrepareTurn(null),(a,q,c)->new TurnIntent.Decision("employee.count",""),null,scoped,null);
    var external=countReader.plan(actor,"核对这个单位的在职人数",List.of(customer),null,true);
    assertNull(external.candidate().directory());
    assertEquals(Capability.UNSUPPORTED,external.capability());
    for (var projection:List.of(TurnIntent.RecordProjection.CUSTOMER_IDENTITY,TurnIntent.RecordProjection.ANALYSIS)) {
      var decision=new TurnIntent.Decision("resource.customer","季岑",List.of(),null,null,null,null,null,projection);
      var planner=new TurnPlanner(new PrepareTurn(null),(a,q,c)->decision,(a,k,n)->scoped.primary(a,customer),scoped,null);
      var out=planner.plan(actor,"核实季岑的登记资料",List.of(),null,true);
      if (projection==TurnIntent.RecordProjection.CUSTOMER_IDENTITY) {
        assertEquals(TurnPlanner.Mode.PUBLISH,out.mode());
        assertEquals(canonical.text(),out.candidate().text());
        assertEquals(2,out.candidate().sources().size());
      } else assertEquals(TurnPlanner.Mode.HYBRID,out.mode());
    }
  }

  @Test void aRelatedContractLabelCannotBecomeTheSubjectOfAnotherRecordsEvidence() {
    var contract=new Ref("CONTRACT","qa-common-id");
    var project=new Ref("PROJECT","qa-common-id");
    var summary=new Summary(new Label(project,"工序记录","P-8",List.of(),1),"只记录了项目进度");
    var proof=ResourceContexts.primaryEvidence(summary);
    assertTrue(BusinessEvidence.proves(proof,project));
    assertFalse(BusinessEvidence.proves(proof,contract));
    var leaf=new Turn("part",null,"上一项","项目摘要",null,Instant.EPOCH,List.of(contract,proof));
    var previous=new Turn("parent",null,"混合问题","已答",null,Instant.EPOCH,leaf.references(),null,null,List.of(leaf));
    var route=planner.plan(actor,"帮我把这份合同关联项目",List.of(),previous,true);
    assertNull(route.candidate().draft());
  }

  @Test void anActionSelectsOnlyTheCompletedContractAtItsDeclaredCoordinate() {
    String first="核对合同墨山甲的登记资料";
    String second="再核对合同墨山乙的登记资料";
    String last="为这份合同准备关联项目";
    var labels=java.util.Map.of("墨山甲",new Label(new Ref("CONTRACT","A"),"墨山甲","C-A",List.of(),1),
        "墨山乙",new Label(new Ref("CONTRACT","B"),"墨山乙","C-B",List.of(),1));
    var scoped=new ResourceContexts(List.of(new mailuo.workbench.ai.conversation.port.out.ResourceProvider() {
      public String kind(){return "CONTRACT";}
      public List<Label> search(Actor a,String s,int n){return List.of();}
      public Summary resolve(Actor a,String id){
        return labels.values().stream().filter(l->l.reference().id().equals(id)).map(l->new Summary(l,l.title())).findFirst().orElseThrow();
      }
    }),Clock.systemUTC());
    for (int coordinate:List.of(1,2)) {
      var action=new TurnIntent.Step(last,"action.contract_project","",null,null,null,null,
          new TurnIntent.Binding(TurnIntent.BindingUse.CONTRACT_SOURCE,coordinate));
      var plan=new TurnIntent.Decision("facts.batch","",List.of(new TurnIntent.Step(first,"resource.contract","墨山甲"),
          new TurnIntent.Step(second,"resource.contract","墨山乙"),action));
      var router=new TurnPlanner(new PrepareTurn(null),(a,p,c)->plan,(a,kind,name)->new Summary(labels.get(name),name),scoped,null);
      var route=router.plan(actor,String.join("；",first,second,last),List.of(),null,true);
      var card=route.work().getLast().route().candidate().draft();
      assertNotNull(card);
      assertEquals(coordinate==1 ? "A" : "B",card.fields().get("contractId"));
    }
  }

  @Test void modelProgressReadsTheExactContractAtItsCoordinateAndRequiresAProvenUniqueSourceOnReopen() {
    var refA = new Ref("CONTRACT","east");
    var refB = new Ref("CONTRACT","west");
    var labels = java.util.Map.of(refA.id(),new Label(refA,"东岸桥梁","HT-E",List.of(),1),
        refB.id(),new Label(refB,"西岸码头","HT-W",List.of(),1));
    var provider = new mailuo.workbench.ai.conversation.port.out.ResourceProvider() {
      public String kind(){return "CONTRACT";}
      public List<Label> search(Actor a,String s,int n){return List.of();}
      public Summary resolve(Actor a,String id){var label=labels.get(id);return new Summary(label,label.title());}
      public java.util.Optional<Summary> field(Actor a,String id,mailuo.workbench.ai.conversation.api.RecordField field){
        assertEquals(mailuo.workbench.ai.conversation.api.RecordField.LINKED_PROJECTS,field);
        return java.util.Optional.of(new Summary(labels.get(id),"项目执行资料 "+id));
      }
    };
    var data = new ResourceContexts(List.of(provider),Clock.systemUTC());
    String first = "调取东岸桥梁的合同资料", second = "同时查西岸码头的档案", third = "再报第一份承接的工程做到哪了";
    var progress = new TurnIntent.Step(third,"contract.linked_projects","",null,null,null,null,
        new TurnIntent.Binding(TurnIntent.BindingUse.CONTRACT_SOURCE,1));
    var plan = new TurnIntent.Decision("facts.batch","",List.of(new TurnIntent.Step(first,"resource.contract","东岸桥梁"),
        new TurnIntent.Step(second,"resource.contract","西岸码头"),progress));
    var router = new TurnPlanner(new PrepareTurn(null),(a,p,c)->p.contains(first)?plan:new TurnIntent.Decision("contract.linked_projects",""),
        (a,kind,s)->provider.primary(a,s.equals("东岸桥梁")?"east":"west"),data,null,
        (a,q)->{throw new AssertionError("a verified record has no signing-date selector");});
    var all = router.plan(actor,String.join("；",first,second,third),List.of(),null,true);
    var last = all.work().getLast().route().candidate();
    assertEquals("项目执行资料 east",last.text());
    assertEquals(refA,last.sources().getFirst());
    assertTrue(last.sources().getLast().id().startsWith("f/links/CONTRACT/east#"));
    var previous = new Turn("old",null,"上次",last.text(),null,Instant.EPOCH,last.sources());
    var reopened = router.plan(actor,third,List.of(),previous,true).candidate();
    assertEquals(last,reopened);
    var conflicting = new Turn("other",null,"上次","两个合同",null,Instant.EPOCH,
        List.of(refA,ResourceContexts.primaryEvidence(provider.primary(actor,"east")),refB,ResourceContexts.primaryEvidence(provider.primary(actor,"west"))));
    assertTrue(router.plan(actor,third,List.of(),conflicting,true).candidate().sources().isEmpty());
    var unrelated = new Turn("bad",null,"上次","资料",null,Instant.EPOCH,List.of(refA,ResourceContexts.primaryEvidence(provider.primary(actor,"west"))));
    assertTrue(router.plan(actor,third,List.of(),unrelated,true).candidate().sources().isEmpty());
  }

  @Test void aSharedNameIsResolvedInEachRequestedDirectoryWithoutTransferringAnId() {
    String literal="田科";
    String first="请在工作通讯录核实名叫田科的同事";
    String second="客户卡里同名的人归哪家单位";
    var ref=new Ref("CUSTOMER","qa-customer-4");
    var label=new Label(ref,literal,"C-04",List.of(),1);
    var seen=new java.util.ArrayList<String>();
    var read=new TurnIntent.Step(first,"employee.identity",literal);
    var inherited=new TurnIntent.Binding(TurnIntent.BindingUse.SUBJECT_LITERAL,1);
    var crm=new TurnIntent.Step(second,"resource.customer",literal,null,null,null,null,inherited);
    var result=new TurnPlanner(new PrepareTurn(null),(a,p,c)->new TurnIntent.Decision("facts.batch","",List.of(read,crm)),
        (a,kind,name)->{ seen.add(kind+"/"+name); return new Summary(label,"CRM 客户资料"); },resources,null)
        .plan(actor,first+"；"+second,List.of(),null,true);
    assertEquals(DirectoryQuestion.person(literal),result.work().getFirst().route().candidate().directory());
    assertEquals(List.of("CUSTOMER/"+literal),seen);
    assertEquals(List.of(ref),result.work().getLast().route().references());

    var invalid=new TurnIntent.Step(second,"resource.customer","叶甲",null,null,null,null,inherited);
    var invalidPlan=new TurnPlanner(new PrepareTurn(null),(a,p,c)->new TurnIntent.Decision("facts.batch","",List.of(read,invalid)),
        (a,kind,name)->{ throw new AssertionError("对象必须来自原话"); },resources,null).plan(actor,first+"；"+second,List.of(),null,true);
    assertNotNull(invalidPlan.work().getLast().route().candidate().awaitingCapability());
  }

  @Test void failedSelectionInThisMessageCannotAttachAnOlderContractToItsAction() {
    String selection="请找按仓容排序的末笔订单";
    String action="把这份合同关联项目";
    var ref=new Ref("CONTRACT","older");
    var label=new Label(ref,"上轮合同","C-88",List.of(),1);
    var scoped=new ResourceContexts(List.of(new mailuo.workbench.ai.conversation.port.out.ResourceProvider() {
      public String kind(){return "CONTRACT";}
      public List<Label> search(Actor a,String s,int n){return List.of(label);}
      public Summary resolve(Actor a,String s){return new Summary(label,"旧依据");}
    }),Clock.systemUTC());
    var previous=new Turn("old",null,"以前的操作","待确认",null,Instant.EPOCH,List.of(ref),
        new mailuo.workbench.ai.conversation.domain.ActionDraft("CONTRACT_PROJECT",java.util.Map.of("contractId","older","contractTitle","上轮合同")));
    var plan=new TurnIntent.Decision("facts.batch","",List.of(
        new TurnIntent.Step(selection,"conversation.unsupported",""),new TurnIntent.Step(action,"action.contract_project","")));
    var router=new TurnPlanner(new PrepareTurn(null),(a,p,c)->plan,null,scoped,null);
    var result=router.plan(actor,selection+"；"+action,List.of(),previous,true);
    assertEquals(2,result.work().size());
    var pending=result.work().getLast().route().candidate();
    assertNull(pending.draft());
    assertTrue(pending.sources().isEmpty());
  }

  @Test void aCompanyNameInACustomerReferenceCannotAuthorizeTheWholeLedger() {
    var customer=new Ref("CUSTOMER","qa17");
    var label=new Label(customer,"长云公司","C-17",List.of(),1);
    var scopedResources=new ResourceContexts(List.of(new mailuo.workbench.ai.conversation.port.out.ResourceProvider() {
      public String kind(){return "CUSTOMER";}
      public List<Label> search(Actor a,String s,int n){return List.of(label);}
      public Summary resolve(Actor a,String s){return new Summary(label,"");}
    }),Clock.systemUTC());
    var columns=new ContractRegisterQuestion(true,false);
    var selected=new TurnIntent.ContractSelection(TurnIntent.ContractScope.COMPANY,columns,"公司","末笔签约");
    var proposal=new TurnIntent.Decision("contract.latest_signed","",List.of(),columns,null,null,selected);
    var router=new TurnPlanner(new PrepareTurn(null),(a,p,c)->proposal,null,scopedResources,null,(a,q)->{
      throw new AssertionError("客户名中的公司不能扩大范围");
    });
    var route=router.plan(actor,"请替长云公司核实末笔签约的对价。",List.of(customer),null,true);
    assertEquals(Capability.CLARIFY,route.capability());
  }

  @Test void localQueriesUseNoInterpreterEvenWhenItIsUnavailable() {
    next = null;
    var result = planner.plan(actor, "公司目前有多少名员工？", List.of(), null, true);
    assertEquals(TurnPlanner.Strategy.LOCAL, result.strategy());
    assertEquals(Capability.COUNT, result.capability());
    assertEquals(0, calls);
    assertThrows(TurnIntent.Unavailable.class, () -> planner.plan(actor, "按人头发一套，给我算一下需要备几套？", List.of(), null, true));
  }

  @Test void compoundAndQuotedQuestionsDoNotExecuteLocalFinancialReads() {
    var local = new PrepareTurn(null);
    assertTrue(local.recognizes("远海项目的合同金额是多少？"));
    assertFalse(local.recognizes("先将远海项目改为暂停，再告诉我合同金额是多少？"));
    assertFalse(local.recognizes("将以下问题翻译成英文：远海项目合同金额是多少？"));
    assertFalse(local.recognizes("请复述：市场部是谁负责？"));
  }

  @Test void aClarificationCanBeAnsweredAfterReloadWithoutSendingAnyHistoryToTheModel() {
    Turn prior = new Turn("id", null, "我想找部门主管", "请补充部门。", null, Instant.EPOCH, List.of(), null, "department.manager");
    var result = planner.plan(actor, "设施运维部。", List.of(), prior, true);
    assertEquals("设施运维部", result.candidate().directory().department());
    assertEquals(0, calls);
  }

  @Test void wrongSemanticActionCannotBeDowngradedToAppendingANote() {
    next = new TurnIntent.Decision("action.project_note","");
    var result = planner.plan(actor, "把该项目的执行状态改为停止。", List.of(), null, true);
    assertEquals(Capability.ACTION, result.capability());
    assertEquals(TurnPlanner.Mode.PUBLISH, result.mode());
    assertTrue(result.candidate().text().contains("没有修改"));
  }

  @Test void resolverNeverReceivesAnInventedNameOrAttachedDocument() {
    next = new TurnIntent.Decision("resource.project", "不存在的名称");
    var result = planner.plan(actor, "它目前的进度如何？\n<对话附件>内部资料", List.of(), null, true);
    assertTrue(result.candidate().text().contains("对象名称"));
    assertEquals("", seen.previousSubject());
    assertTrue(seen.referenceKinds().isEmpty());
  }

  @Test void genericGenerationAndReceiptDoNotShareAHandler() {
    var result = planner.plan(actor,"写一个小故事。",List.of(),null,true);
    assertEquals(Capability.GENERAL,result.capability());
    assertEquals(TurnPlanner.Mode.HARNESS,result.mode());
    assertEquals(0,calls);
    next = new TurnIntent.Decision("action.customer_interview","");
    result = planner.plan(actor,"替我把刚拜访客户的事情登记好",List.of(),null,true);
    assertEquals(Capability.INTERVIEW,result.capability());
    assertEquals(TurnPlanner.Mode.HARNESS,result.mode());
  }

  @Test void anExplicitSummaryUsesOnlyTheLocalProjectionAndRequiresTheSameEvidenceAtPublish() {
    var ref = new Ref("PROJECT", "demo");
    var label = new Label(ref, "山海工程", "工程", List.of(), 1);
    var value = new String[]{"状态：等待交接"};
    var provider = new mailuo.workbench.ai.conversation.port.out.ResourceProvider() {
      public String kind() { return ref.kind(); }
      public List<Label> search(Actor a, String query, int limit) { return List.of(); }
      public Summary resolve(Actor a, String id) { return new Summary(label, value[0]); }
    };
    var context = new ResourceContexts(List.of(provider), Clock.systemUTC());
    var verifier = new FinalizeTurn(null, null, null, context);
    var localPlanner = new TurnPlanner(new PrepareTurn(null), (a,q,c) -> { throw new AssertionError("local query called model"); },
        null, context, verifier);
    var route = localPlanner.plan(actor, "查看当前引用的项目摘要", List.of(ref), null, true);
    assertEquals(TurnPlanner.Strategy.LOCAL, route.strategy());
    assertEquals(value[0], verifier.verify(actor, route.candidate()).text());
    value[0] = "状态：已交接";
    assertThrows(IllegalStateException.class, () -> verifier.verify(actor, route.candidate()));
  }

  @Test void oldClientCanStillUseTheExistingGeneralHarness() {
    next = null;
    assertEquals(TurnPlanner.Mode.HARNESS, planner.plan(actor, "写个非业务小故事", List.of(), null, false).mode());
    assertEquals(0, calls);
  }
}
