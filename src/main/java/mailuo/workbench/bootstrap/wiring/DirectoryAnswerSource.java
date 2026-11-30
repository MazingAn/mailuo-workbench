package mailuo.workbench.bootstrap.wiring;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import mailuo.workbench.ai.conversation.api.ResourceContext.Label;
import mailuo.workbench.ai.conversation.api.ResourceContext.Ref;
import mailuo.workbench.ai.conversation.api.ResourceContext.Summary;
import mailuo.workbench.ai.conversation.application.AgentConversations;
import mailuo.workbench.ai.conversation.application.DirectoryQuestion;
import mailuo.workbench.ai.conversation.application.DirectoryQuestion.Kind;
import mailuo.workbench.ai.conversation.application.DirectoryQuestion.Resolution;
import mailuo.workbench.ai.conversation.port.out.ResourceProvider;
import mailuo.workbench.platform.directory.api.WorkplacePeople;
import mailuo.workbench.platform.directory.api.WorkplacePeople.DepartmentManager;
import mailuo.workbench.platform.directory.api.WorkplacePeople.DepartmentRoster;
import mailuo.workbench.platform.directory.api.WorkplacePeople.Roster;
import mailuo.workbench.platform.identity.api.Actor;
import org.springframework.stereotype.Component;

/** Historical answers stay readable only while the same workplace facts are visible to the reader. */
@Component
final class DirectoryAnswerSource implements DirectoryQuestion.Answers, ResourceProvider {
  private static final int LIST_BUDGET = 5700;
  private final WorkplacePeople people;

  DirectoryAnswerSource(WorkplacePeople people) { this.people = people; }

  @Override public String kind() { return DirectoryQuestion.SOURCE; }

  @Override public List<Label> search(Actor actor, String query, int limit) { return List.of(); }

  @Override public boolean matchesDepartment(Actor actor, String literal) {
    return people.departmentManager(actor, literal).status() != WorkplacePeople.ManagerStatus.NOT_FOUND;
  }

  @Override public Summary answer(Actor actor, DirectoryQuestion question) {
    return switch (question.kind()) {
      case COUNT -> summary("count", "在职员工人数", "工作通讯录中，当前可见的在职员工有 " + people.roster(actor).count() + " 人。");
      case ROSTER -> summary("roster", "在职员工名单", rosterText(people.roster(actor)));
      case OWN_COMPANY_COUNT -> summary("own-count", "本公司在职员工人数",
          "按本公司工作通讯录口径，当前可见的在职员工有 " + people.roster(actor).count() + " 人。");
      case OWN_COMPANY_ROSTER -> summary("own-roster", "本公司在职员工名单",
          "以下只列本公司在职人员。"+rosterText(people.roster(actor)));
      case DEPT_COUNT, DEPT_ROSTER -> departmentAnswer(question, people.departmentRoster(actor, question.department()));
      case PERSON, PERSON_ID -> personAnswer(actor, question).summary();
      case MANAGER -> {
        var query = question.department();
        var manager = people.departmentManager(actor, query);
        yield summary("m/" + query, "部门负责人", managerText(manager, query));
      }
    };
  }

  @Override public Resolution resolveQuestion(Actor actor, DirectoryQuestion question) {
    return question.kind() == Kind.PERSON || question.kind() == Kind.PERSON_ID ? personAnswer(actor, question) : DirectoryQuestion.Answers.super.resolveQuestion(actor, question);
  }

  private Resolution personAnswer(Actor actor, DirectoryQuestion question) {
    var matches = people.byExactNameOrId(actor, question.subject());
    if (question.kind() == Kind.PERSON_ID) matches = matches.stream().filter(p -> p.id().equals(question.subject())).toList();
    return employeeMatches(question, matches);
  }

  @Override public java.util.Optional<Summary> checkedEmployee(Actor actor, DirectoryQuestion.EmployeeHint hint) {
    var matches = people.byExactNameOrId(actor, hint.id());
    if (matches.size() != 1 || !matches.getFirst().id().equals(hint.id()) || !matches.getFirst().name().equals(hint.name()))
      return java.util.Optional.empty();
    return java.util.Optional.of(employeeMatches(DirectoryQuestion.person(hint.id()), matches).summary());
  }

  private Resolution employeeMatches(DirectoryQuestion question, List<WorkplacePeople.Person> matches) {
    var displayed = new java.util.ArrayList<DirectoryQuestion.EmployeeOption>();
    var answer = summary((question.kind() == Kind.PERSON_ID ? "i/" : "p/") + question.subject(), "员工工作身份", identityText(matches, displayed));
    return new Resolution(answer, matches.size() > 1, matches.isEmpty(), displayed);
  }

  private static String identityText(List<WorkplacePeople.Person> matches, List<DirectoryQuestion.EmployeeOption> displayed) {
    if (matches.isEmpty())
      return "当前可见的在职员工工作通讯录中，没有与该姓名或员工编号完全匹配的记录。请核对姓名或员工编号。";
    if (matches.size() == 1) {
      var person = matches.getFirst();
      displayed.add(new DirectoryQuestion.EmployeeOption(person.id(), person.name()));
      String department = person.organizationName() == null ? "未登记" : person.organizationName();
      String positions = person.positions().isEmpty() ? "未登记" : String.join("、", person.positions());
      String answer = "在职员工" + person.name() + "（员工编号 " + person.id() + "），主归属部门：" + department
          + "。当前岗位：" + positions + "。";
      if (!person.managedDepartments().isEmpty())
        answer += "登记负责的部门：" + String.join("、", person.managedDepartments()) + "。";
      return answer;
    }
    var text = new StringBuilder("当前工作通讯录有 ").append(matches.size()).append(" 位在职员工匹配，请用员工编号确认要查哪一位。");
    for (var person : matches) {
      String line = person.name() + "（员工编号 " + person.id()
          + (person.organizationName() == null ? "" : "，" + person.organizationName()) + "）";
      if (text.length() + line.length() + 1 > LIST_BUDGET) {
        text.append("\n其余匹配人员已省略。");
        break;
      }
      text.append('\n').append(line);
      displayed.add(new DirectoryQuestion.EmployeeOption(person.id(), person.name()));
    }
    return text.toString();
  }

  private Summary departmentAnswer(DirectoryQuestion query, DepartmentRoster result) {
    boolean names = query.kind() == Kind.DEPT_ROSTER;
    String text = switch (result.status()) {
      case NOT_FOUND -> "当前可见的工作通讯录和组织中未找到“" + query.department() + "”。请核对部门名称。";
      case AMBIGUOUS -> ambiguous(result.candidates());
      case FOUND -> {
        var heading = "以当前主归属部门统计，“" + result.department() + "”有 " + result.roster().count() + " 名在职员工。";
        yield names ? namesText(heading, result.roster()) : heading;
      }
    };
    // Bind the snapshot to this specific organization even when a replacement has the same name and headcount.
    String hash = digest(result.status() + "\n" + result.organizationId() + "\n" + text);
    return summary((names ? "dr/" : "dc/") + query.department(), names ? "部门在职员工名单" : "部门在职员工人数", text, hash);
  }

  private Summary summary(String key, String title, String text) {
    return summary(key,title,text,digest(text));
  }

  private Summary summary(String key, String title, String text, String hash) {
    var label = new Label(new Ref(kind(), key + "#" + hash), title, "公司工作通讯录", List.of("通讯录"), 1);
    return new Summary(label, text);
  }

  private static String rosterText(Roster roster) {
    if (roster.count() == 0) return "公司工作通讯录中当前有 0 名在职员工。";
    return namesText("工作通讯录中，当前可见的在职员工有 " + roster.count() + " 人。", roster);
  }

  private static String namesText(String heading, Roster roster) {
    if (roster.count() == 0) return heading;
    var occurrences = new LinkedHashMap<String, Integer>();
    roster.names().forEach(name -> occurrences.merge(name, 1, Integer::sum));
    var result = new StringBuilder(heading).append('\n');
    int groups = 0, shown = 0;
    for (var entry : occurrences.entrySet()) {
      var name = entry.getKey();
      if (entry.getValue() > 1) name += "（" + entry.getValue() + " 人同名）";
      if (result.length() + name.length() + 2 > LIST_BUDGET) break;
      if (groups > 0) result.append(groups % 10 == 0 ? "\n" : "、");
      result.append(name);
      shown += entry.getValue();
      groups++;
    }
    if (shown < roster.count()) result.append("\n另有 ").append(roster.count() - shown).append(" 人未列出。");
    return result.toString();
  }

  private static String managerText(DepartmentManager result, String query) {
    return switch (result.status()) {
      case FOUND -> result.department() + "的负责人是" + result.manager() + "。";
      case AMBIGUOUS -> ambiguous(result.candidates());
      case NOT_FOUND -> "公司工作通讯录中未找到“" + query + "”。请核对部门名称。";
      case UNASSIGNED -> result.department() + "尚未登记负责人。";
      case UNAVAILABLE -> result.department() + "已登记负责人，当前无法核实其在职信息。";
    };
  }

  private static String ambiguous(List<String> candidates) {
    var text = new StringBuilder("查到多个匹配的部门，请用完整部门名称再问一次。");
    for (var candidate : candidates) {
      if (text.length() + candidate.length() + 1 > LIST_BUDGET) {
        text.append("\n其余匹配部门已省略。");
        break;
      }
      text.append('\n').append(candidate);
    }
    return text.toString();
  }

  @Override public Summary resolve(Actor actor, String id) {
    if (id == null || id.length() > 256) throw new AgentConversations.Missing();
    int separator = id.lastIndexOf('#');
    if (separator < 1 || id.length() - separator - 1 != 43) throw new AgentConversations.Missing();
    DirectoryQuestion question = DirectoryQuestion.fromSourceKey(id);
    if (question == null) throw new AgentConversations.Missing();
    var current = answer(actor, question);
    if (!current.label().reference().id().equals(id)) throw new AgentConversations.Missing();
    return current;
  }

  private static String digest(String text) {
    try {
      var bytes = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
      return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
  }
}
