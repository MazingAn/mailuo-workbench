package mailuo.workbench.ai.conversation.application;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import java.time.Clock;
import java.util.concurrent.atomic.AtomicInteger;
import mailuo.workbench.ai.conversation.api.ResourceContext.*;
import mailuo.workbench.ai.conversation.application.TurnIntent.*;
import mailuo.workbench.platform.identity.api.Actor;
import org.junit.jupiter.api.Test;

class ContractReadPlanTests {
  private final Context fresh=new Context("","",List.of());

  private Step read(String clause,String customer,String period,boolean price,boolean profit) {
    var fields=new ContractRegisterQuestion(price,profit,period);
    var scope=customer.isEmpty()?ContractScope.COMPANY:ContractScope.CUSTOMER;
    return new Step(clause,Capability.LATEST_CONTRACT.id(),customer,fields,null,null,new ContractSelection(scope,fields,customer,""));
  }

  private ContractReadPlan.Result normalize(Context context,Step... raw) {
    var steps=List.of(raw);
    return ContractReadPlan.normalize(String.join("，",steps.stream().map(Step::clause).toList()),new Decision("facts.batch","",steps),context);
  }

  @Test void sameNamedCustomerGetsTheUnionOfRequestedFieldsIncludingFullLiteralBounds() {
    var a=read("核实云砚最近签的合同价格","云砚","",true,false);
    var b=read("再看云砚这张的利润","云砚","",false,true);
    var result=normalize(fresh,a,b);
    assertEquals(List.of(1,1),result.rawToNormalized());
    assertEquals("contract.latest_signed",result.decision().capability());
    assertEquals("云砚",result.decision().subject());
    assertEquals(new ContractRegisterQuestion(true,true),result.decision().columns());
    assertEquals(new ContractReadPlan.Span(0,a.clause().length()+1+b.clause().length()),result.spans().getFirst());
  }

  @Test void differentSelectorsRelationsAndUnverifiedSourcesRemainIndependent() {
    var a=read("核实云砚最近的合同价格","云砚","",true,false);
    for (var other:List.of(read("报告云竹合同的编号","云竹","",false,false),
        read("还要全公司签约最晚的一份","", "",false,false),
        read("另列云砚在2024年签订的一份","云砚","2024",false,false),
        read("报出云砚所属单位合同的签订日","云砚","",false,false),
        read("换成云砚的另一份合同","云砚","",false,false),
        new Step("查云砚合同的利润",Capability.LATEST_CONTRACT.id(),"云砚",new ContractRegisterQuestion(false,true)))) {
      assertEquals(List.of(a,other),normalize(fresh,a,other).decision().steps());
    }
    var b=read("还要云砚这个合同的利润","云砚","",false,true);
    var restricted=new Context("","",List.of("CONTRACT"));
    assertEquals(List.of(a,b),normalize(restricted,a,b).decision().steps());
    var file=read("招呼我一下全司合同价款","", "",true,false);
    var later=read("查询澄江项目关系中的协议名称","", "",false,false);
    var named=new Context("","",List.of(),List.of(new Mention("PROJECT","澄江")));
    assertEquals(List.of(file,later),normalize(named,file,later).decision().steps());
    var middle=new Step("另外列本司同事","employee.roster","");
    assertEquals(List.of(a,middle,b),normalize(fresh,a,middle,b).decision().steps());
  }

  @Test void identicalSpellingFromDifferentSourceStepsDoesNotMerge() {
    var lookup=new Step("核对圆石的员工记录",Capability.PERSON.id(),"圆石");
    var a=read("核对圆石名下的合同价格","圆石","",true,false);
    var b=new Step("再看同名客户的合同利润",a.capability(),a.subject(),a.columns(),null,null,a.contractSelection(),
        new Binding(BindingUse.SUBJECT_LITERAL,1));
    assertEquals(List.of(lookup,a,b),normalize(fresh,lookup,a,b).decision().steps());
  }

  @Test void executionCallsTheContractRegisterOnceForTheNameAndPrice() {
    var person=new Step("核对制程部主管",Capability.MANAGER.id(),"制程部");
    var price=read("本司签约最晚的条目请出示金额","", "",true,false);
    var title=read("并给出这份记录的编号","", "",false,false);
    var raw=new Decision("facts.batch","",List.of(person,price,title));
    var reads=new AtomicInteger();
    var planner=new TurnPlanner(new PrepareTurn(null),(actor,prompt,context)->ContractReadPlan.normalize(prompt,raw,context).decision(),
        null,new ResourceContexts(List.of(),Clock.systemUTC()),null,(actor,query)->{
          assertTrue(query.price());
          reads.incrementAndGet();
          return new Summary(new Label(new Ref(ContractRegisterQuestion.SOURCE,"qa-selected"),"抽检合同","QA-417",List.of(),1),"抽检合同 QA-417，登记价 13,480 元。");
        });
    var result=planner.plan(new Actor("test"),person.clause()+"；"+price.clause()+"；"+title.clause(),List.of(),null,true);
    assertEquals(2,result.work().size());
    assertEquals(price.clause()+"；"+title.clause(),result.work().getLast().clause());
    assertEquals("抽检合同 QA-417，登记价 13,480 元。",result.work().getLast().route().candidate().text());
    assertEquals(1,reads.get());
  }
}
