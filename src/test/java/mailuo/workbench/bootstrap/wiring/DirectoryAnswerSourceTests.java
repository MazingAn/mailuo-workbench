package mailuo.workbench.bootstrap.wiring;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Clock;
import java.util.List;
import java.util.stream.IntStream;
import mailuo.workbench.ai.conversation.application.DirectoryQuestion;
import mailuo.workbench.ai.conversation.application.DirectoryQuestion.Kind;
import mailuo.workbench.ai.conversation.application.ResourceContexts;
import mailuo.workbench.platform.directory.api.WorkplacePeople;
import mailuo.workbench.platform.identity.api.AccessDenied;
import mailuo.workbench.platform.identity.api.Actor;
import org.junit.jupiter.api.Test;

class DirectoryAnswerSourceTests {
  private final Actor reader = new Actor("reader");
  private final People people = new People();
  private final DirectoryAnswerSource source = new DirectoryAnswerSource(people);
  private final ResourceContexts resources = new ResourceContexts(List.of(source), Clock.systemUTC());

  @Test void historyRechecksEmployeeNamesButACountOnlyDependsOnTheCount() {
    var count = source.answer(reader, new DirectoryQuestion(Kind.COUNT, null));
    assertEquals("工作通讯录中，当前可见的在职员工有 3 人。", count.text());
    var roster = source.answer(reader, new DirectoryQuestion(Kind.ROSTER, null));
    assertTrue(roster.text().contains("李明（2 人同名）"));
    var refs = List.of(count.label().reference(), roster.label().reference());
    assertEquals(refs, resources.authorized(reader, refs));

    people.names = List.of("李明", "王清", "周安");
    assertEquals(List.of(count.label().reference()), resources.authorized(reader, refs));
    assertTrue(resources.authorized(new Actor("former-employee"), refs).isEmpty());
  }

  @Test void employerLimitedAnswerNamesThePopulationAndRechecksItsOwnEvidence() {
    var result = source.answer(reader, new DirectoryQuestion(Kind.OWN_COMPANY_COUNT, null));
    assertTrue(result.text().contains("本公司工作通讯录"));
    assertTrue(result.text().contains("3 人"));
    var refs=List.of(result.label().reference());
    assertEquals(refs, resources.authorized(reader,refs));
    people.names=List.of();
    assertTrue(resources.authorized(reader,refs).isEmpty());
  }

  @Test void aManagerChangeOrNewAmbiguityRemovesTheOldAnswer() {
    var question = new DirectoryQuestion(Kind.MANAGER, "市场部");
    var found = source.answer(reader, question);
    assertEquals("市场营销部的负责人是陈青。", found.text());
    var refs = List.of(found.label().reference());
    assertEquals(refs, resources.authorized(reader, refs));
    assertTrue(resources.authorized(new Actor("former-employee"), refs).isEmpty());

    people.manager = new WorkplacePeople.DepartmentManager(WorkplacePeople.ManagerStatus.AMBIGUOUS, null, null,
        List.of("华北/市场营销部", "华南/市场销售部"));
    assertTrue(resources.authorized(reader, refs).isEmpty());
    assertTrue(source.answer(reader, question).text().contains("华南/市场销售部"));
    people.manager = new WorkplacePeople.DepartmentManager(WorkplacePeople.ManagerStatus.UNAVAILABLE, "市场营销部", null, List.of());
    assertTrue(source.answer(reader, question).text().contains("无法核实"));
  }

  @Test void largeRosterStopsBeforeTheResourceLimitAndAccountsForEveryOmittedEmployee() {
    people.names = IntStream.range(0, 2000).mapToObj(i -> "测试姓名" + i).toList();
    var answer = source.answer(reader, new DirectoryQuestion(Kind.ROSTER, null));
    assertTrue(answer.text().length() < 6000);
    int shown = answer.text().split("测试姓名", -1).length - 1;
    assertTrue(shown > 0 && shown < people.names.size());
    assertTrue(answer.text().endsWith("另有 " + (2000 - shown) + " 人未列出。"));
    assertEquals(answer, source.resolve(reader, answer.label().reference().id()));
  }

  @Test void aDepartmentAnswerIsBoundToTheVisibleOrganizationAndTheFactsThatWereActuallyShown() {
    var count = source.answer(reader, new DirectoryQuestion(Kind.DEPT_COUNT,"排程组"));
    var names = source.answer(reader, new DirectoryQuestion(Kind.DEPT_ROSTER,"排程组"));
    assertTrue(count.text().contains("当前主归属部门"));
    assertTrue(count.text().contains("2 名"));
    assertTrue(names.text().contains("夏青、董萱"));
    assertFalse(names.text().contains("李明"));
    assertEquals(new DirectoryQuestion(Kind.DEPT_COUNT,"排程组"), DirectoryQuestion.fromSourceKey(count.label().reference().id()));
    var refs = List.of(count.label().reference(), names.label().reference());
    assertEquals(refs,resources.authorized(reader,refs));
    people.departmentNames = List.of("夏青","新同事");
    assertEquals(List.of(count.label().reference()),resources.authorized(reader,refs));
    people.departmentId = "same-name-replacement";
    assertTrue(resources.authorized(reader,refs).isEmpty());
    assertTrue(resources.authorized(new Actor("former-employee"),refs).isEmpty());
  }

  private static final class People implements WorkplacePeople {
    List<String> names = List.of("李明", "李明", "王清");
    String departmentId = "direct-home";
    List<String> departmentNames = List.of("夏青","董萱");
    @Override public DepartmentRoster departmentRoster(Actor actor, String department) {
      if (!actor.employeeId().equals("reader")) throw new AccessDenied();
      return new DepartmentRoster(DepartmentStatus.FOUND, departmentId, department,
          new Roster(departmentNames.size(), departmentNames), List.of());
    }
    DepartmentManager manager = new DepartmentManager(ManagerStatus.FOUND, "市场营销部", "陈青", List.of());

    @Override public List<Person> list(Actor actor) { throw new AssertionError("不应读取完整员工条目"); }

    @Override public Roster roster(Actor actor) {
      if (!actor.employeeId().equals("reader")) throw new AccessDenied();
      return new Roster(names.size(), names);
    }

    @Override public DepartmentManager departmentManager(Actor actor, String department) {
      if (!actor.employeeId().equals("reader")) throw new AccessDenied();
      assertEquals("市场部", department);
      return manager;
    }
  }
}
