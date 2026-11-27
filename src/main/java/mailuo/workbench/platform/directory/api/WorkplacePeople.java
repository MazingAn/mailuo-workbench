package mailuo.workbench.platform.directory.api;

import java.util.List;
import mailuo.workbench.platform.identity.api.Actor;

/** 公司工作通讯录。只含工作身份，不授予读取员工档案、账号、联系方式或测评的权限。 */
public interface WorkplacePeople {
  record Person(String id, String name, String organizationId, String organizationName, List<String> positions) {
    public Person { positions = List.copyOf(positions); }
  }
  List<Person> list(Actor actor);
  default Person require(Actor actor, String id) {
    return list(actor).stream().filter(person -> person.id().equals(id)).findFirst()
        .orElseThrow(() -> new IllegalArgumentException("当前工作通讯录中没有此员工"));
  }
}
