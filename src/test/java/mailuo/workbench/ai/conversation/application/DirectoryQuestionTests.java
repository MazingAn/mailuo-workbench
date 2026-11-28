package mailuo.workbench.ai.conversation.application;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;

class DirectoryQuestionTests {
  @Test void recognizesSpokenRosterOrCountWithoutAName() {
    for (var prompt : List.of(
        "你好，你能识别我说的话吗？如果能识别我说的话，你告诉我，我们公司现在有多少人，分别是谁。",
        "公司现在有多少位在职员工，他们分别叫什么名字？",
        "咱们公司现在有哪些员工？","列出本公司的在职员工名单。"))
      assertEquals(DirectoryQuestion.Kind.ROSTER, DirectoryQuestion.parse(prompt).kind(), prompt);
    for (var prompt : List.of("请问我们公司有几名员工？", "全公司的员工人数是多少？", "本单位一共多少人"))
      assertEquals(DirectoryQuestion.Kind.COUNT, DirectoryQuestion.parse(prompt).kind(), prompt);
    assertTrue(DirectoryQuestion.requestsPreviousNames("那他们分别是谁？"));
  }

  @Test void readsTheDepartmentFromTheQuestion() {
    for (var prompt : List.of("那你帮我查一下市场部是谁在负责？目前。", "现在谁负责市场部？",
        "目前市场部的负责人是哪位？", "谁是市场部的主管？"))
      assertEquals("市场部", DirectoryQuestion.parse(prompt).department(), prompt);
    assertEquals("研发部", DirectoryQuestion.parse("那研发部现在谁负责？").department());
    assertEquals("客户服务部", DirectoryQuestion.parse("请问客户服务部负责人是谁？").department());
    assertEquals("总公司/华东/市场部（org-1）",
        DirectoryQuestion.parse("总公司/华东/市场部（org-1）的负责人是谁？").department());
  }

  @Test void leavesOtherBusinessAndHistoricalQuestionsToTheHarness() {
    for (var prompt : List.of("王晨是我们公司的哪位员工？","请删除公司员工名单",
        "去年市场部是谁负责的？","某客户公司市场部谁负责？","我想知道这份合同由谁负责",
        "那我要怎么管理市场部？","公司现在有多少份合同？","翻译：我们公司有几名员工？",
        "帮我把部门负责人改成王晨","明年公司会有多少人","你能识别我说的话吗？"))
      assertNull(DirectoryQuestion.parse(prompt), prompt);
  }

  @Test void countsAndNamesUseTheExplicitHomeDepartment() {
    assertEquals(new DirectoryQuestion(DirectoryQuestion.Kind.DEPT_COUNT,"装配组"), DirectoryQuestion.parse("装配组目前共有几位同事？"));
    assertEquals(new DirectoryQuestion(DirectoryQuestion.Kind.DEPT_ROSTER,"客户服务部"), DirectoryQuestion.parse("列出客户服务部的在职员工名单。"));
    var scope = DirectoryRequestScope.forStatistics("盘一盘人手，范围限于图文中心，其余部门先不计。","");
    assertEquals(DirectoryRequestScope.Area.DEPARTMENT,scope.area());
    assertEquals("图文中心",scope.department());
    assertEquals(DirectoryRequestScope.Area.DEPARTMENT,DirectoryRequestScope.forStatistics("这个部门现在人数多少？","").area());
    assertEquals("",DirectoryRequestScope.forStatistics("这个部门现在人数多少？","").department());
  }

  @Test void aDeclaredRosterFilterMustBeOneTheDirectoryActuallyApplies() {
    String request="按主归属统计，运输部有多少在职员工？";
    assertTrue(DirectoryRequestScope.acceptsDeclaredCondition(request,"运输部","按主归属统计"));
    assertTrue(DirectoryRequestScope.acceptsDeclaredCondition(request,"运输部","在职员工"));
    assertFalse(DirectoryRequestScope.acceptsDeclaredCondition(request,"运输部","工程部"));
    assertFalse(DirectoryRequestScope.acceptsDeclaredCondition("运输部上月在职员工有多少","运输部","在职员工"));
    assertFalse(DirectoryRequestScope.acceptsDeclaredCondition("运输部还包括兼职同事吗","运输部","兼职"));
    assertFalse(DirectoryRequestScope.acceptsDeclaredCondition("除运输部之外的在职人数","运输部","除运输部之外"));
  }

  @Test void aValidatedEmployerScopeKeepsReportingContextSeparateFromPopulationFilters() {
    String field="装订清册时需要抄录公司当前的在职人员总数。";
    assertEquals(DirectoryRequestScope.Area.COMPANY,DirectoryRequestScope.forStatistics(field,"",true).area());
    for (String text:List.of("材料用甲方公司的在职人数","请列公司上个季度人数","本公司试用员工有几位",
        "表上要用子公司在职人数","核对公司的工程师人数"))
      assertEquals(DirectoryRequestScope.Area.UNSUPPORTED,DirectoryRequestScope.forStatistics(text,"",true).area(),text);
    assertEquals(DirectoryRequestScope.Area.UNSUPPORTED,DirectoryRequestScope.forStatistics("橙海公司的在职人数","",false).area());
  }

  @Test void unsupportedMeasuresPeriodsPopulationsAndNonCurrentManagersCannotUseTodaysRoster() {
    for (String prompt : List.of("本公司上一财年有多少正式员工？","上个季度最后一天，有几名职工？",
        "全公司有多少位月薪两万左右的同事？","印制部多少人兼任协调员？","本公司有多少员工符合上周的出勤要求？",
        "南海供应商公司的在职人数是多少？","把所有子部门的员工也算上，材料科有多少人？",
        "公司佩戴护目镜的同事有几位？","本公司特邀员工共有多少？","装配组与检修组的人数是多少？"))
      assertEquals(DirectoryRequestScope.Area.UNSUPPORTED,DirectoryRequestScope.forStatistics(prompt,"").area(),prompt);
    for (String prompt : List.of("谁是装配组上一任主管？","北辰公司的装配组现由谁负责？","刚才提到的那个部门三年前是谁管的？"))
      assertFalse(DirectoryRequestScope.currentManager(prompt,""),prompt);
    assertTrue(DirectoryRequestScope.currentManager("本公司现在谁负责装配组？","装配组"));
    assertEquals(DirectoryRequestScope.Area.COMPANY,DirectoryRequestScope.forStatistics("做材料要个数。全公司在岗人员有几位？","").area());
    assertEquals(DirectoryRequestScope.Area.COMPANY,DirectoryRequestScope.forStatistics("按人头发一套，算需要备几套？","").area());
  }
}
