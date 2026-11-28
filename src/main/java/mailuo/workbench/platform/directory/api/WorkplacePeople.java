package mailuo.workbench.platform.directory.api;

import java.util.List;
import mailuo.workbench.platform.identity.api.Actor;

/** 公司工作通讯录。只含工作身份，不授予读取员工档案、账号、联系方式或测评的权限。 */
public interface WorkplacePeople {
  record Person(String id, String name, String organizationId, String organizationName,
                List<String> positions, List<String> managedDepartments) {
    public Person {
      positions = List.copyOf(positions);
      managedDepartments = List.copyOf(managedDepartments);
    }
  }
  record Roster(int count, List<String> names) {
    public Roster { names = List.copyOf(names); }
  }
  enum DepartmentStatus { FOUND, AMBIGUOUS, NOT_FOUND }
  record DepartmentRoster(DepartmentStatus status, String organizationId, String department,
                          Roster roster, List<String> candidates) {
    public DepartmentRoster { candidates = List.copyOf(candidates); }
  }
  enum ManagerStatus { FOUND, AMBIGUOUS, NOT_FOUND, UNASSIGNED, UNAVAILABLE }
  record DepartmentManager(ManagerStatus status, String department, String manager, List<String> candidates) {
    public DepartmentManager { candidates = List.copyOf(candidates); }
  }

  List<Person> list(Actor actor);
  default List<Person> byExactNameOrId(Actor actor, String literal) {
    return list(actor).stream().filter(person -> person.id().equals(literal) || person.name().equals(literal)).toList();
  }
  Roster roster(Actor actor);
  DepartmentRoster departmentRoster(Actor actor, String department);
  DepartmentManager departmentManager(Actor actor, String department);
  default Person require(Actor actor, String id) {
    return list(actor).stream().filter(person -> person.id().equals(id)).findFirst()
        .orElseThrow(() -> new IllegalArgumentException("当前工作通讯录中没有此员工"));
  }
}
