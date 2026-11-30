package mailuo.workbench.ai.conversation.application;

import java.util.regex.Pattern;
import mailuo.workbench.ai.conversation.api.ResourceContext.Summary;
import mailuo.workbench.platform.identity.api.Actor;

/** The narrow, current workplace facts that the workstation can answer directly. */
public record DirectoryQuestion(Kind kind, String department) {
  public enum Kind { COUNT, ROSTER, OWN_COMPANY_COUNT, OWN_COMPANY_ROSTER, DEPT_COUNT, DEPT_ROSTER, MANAGER, PERSON, PERSON_ID }
  public record EmployeeOption(String id, String name) {
    String description() { return name + "（员工编号 " + id + "）"; }
  }
  public record Resolution(Summary summary, boolean needsInput, boolean exactMiss, java.util.List<EmployeeOption> displayed) {
    public Resolution { displayed = java.util.List.copyOf(displayed); }
    public Resolution(Summary summary, boolean needsInput, boolean exactMiss) {
      this(summary, needsInput, exactMiss, java.util.List.of());
    }
  }
  public record EmployeeHint(String literal, String id, String name) {
    static void validate(java.util.List<String> allowedLiterals, java.util.List<EmployeeHint> hints) {
      if (hints == null || hints.size() > 32 || hints.stream().anyMatch(h -> h == null || h.literal == null
          || !allowedLiterals.contains(h.literal) || !validText(h.id) || !validText(h.name))
          || hints.stream().collect(java.util.stream.Collectors.groupingBy(EmployeeHint::literal,
              java.util.stream.Collectors.counting())).values().stream().anyMatch(count -> count > 4))
        throw new IllegalArgumentException("员工候选与待核对的原词不符");
    }
    private static boolean validText(String value) {
      return value != null && !value.isBlank() && value.length() <= 200 && value.chars().noneMatch(Character::isISOControl);
    }
  }
  public interface Answers {
    Summary answer(Actor actor, DirectoryQuestion question);
    default boolean matchesDepartment(Actor actor, String literal) { return false; }
    default Resolution resolveQuestion(Actor actor, DirectoryQuestion question) {
      return new Resolution(answer(actor, question), false, false);
    }
    default java.util.Optional<Summary> checkedEmployee(Actor actor, EmployeeHint hint) { return java.util.Optional.empty(); }
  }
  public static final String SOURCE = "WORKPLACE_DIRECTORY";

  private static final String COMPANY = "(?:(?:我们|咱们|咱|本|全|整个)?(?:公司|单位)|全司)(?:里|内)?(?:的)?";
  private static final String STAFF = "(?:在职|现有)?(?:员工|职工|同事|人员)";
  private static final String WHEN = "(?:(?:现在|目前|当前|现阶段|一共|总共|共有|共计|总计|合计|一共有|共有的))*";
  private static final String WHO = "(?:(?:他们|这些人|员工|人员)?(?:都|各|分别|具体)*"
      + "(?:是谁|有谁|叫什么(?:名字)?|有哪些(?:人|员工|同事)?|是哪几(?:个|位|名)(?:员工|同事)?))";
  private static final String COUNT_BODY = WHEN
      + "(?:(?:有|有在职)?(?:多少|几)(?:个|名|位)?(?:在职)?(?:人|员工|职工|同事|人员)"
      + "|(?:" + STAFF + ")?(?:总人数|人数|总数|数量)(?:一共|总共)?(?:有|是|为)?多少"
      + "|" + STAFF + "(?:一共|总共)?(?:有)?多少(?:人|位|名)?)"
      + "(?<names>" + WHO + "|(?:请)?(?:列出|列一下|列下)(?:全部|所有|他们的)?(?:员工)?(?:姓名|名单|名字))?";
  private static final String ROSTER_BODY = WHEN
      + "(?:(?:所有|全体|全部)?(?:" + STAFF + ")?(?:的)?(?:姓名名单|花名册|名单)"
      + "|(?:都)?有(?:哪些|哪几位|哪几名)(?:在职)?(?:员工|人员|同事|人)|(?:都)?有谁"
      + "|" + STAFF + WHO + "|(?:所有|全体|全部)?" + STAFF + "(?:都有谁|有谁|的姓名|的名字))";
  private static final Pattern COUNT = Pattern.compile(COMPANY + COUNT_BODY);
  private static final Pattern ROSTER = Pattern.compile(COMPANY + ROSTER_BODY);
  private static final Pattern NAMES_FOLLOWUP = Pattern.compile("(?:那)?(?:" + WHO + "|(?:员工|人员)?名单)");

  private static final String UNIT = "(?<unit>[\\p{IsHan}A-Za-z0-9·&（）()/\\-]{1,150}?(?:部门|事业部|部|中心|处|科|组|办公室)(?:（[A-Za-z0-9_\\-]{1,48}）)?)";
  private static final String HOME = "(?:" + COMPANY + ")?(?:主归属(?:于)?|归属(?:于)?|隶属(?:于)?)?" + UNIT + "(?:里|内)?(?:的)?";
  private static final Pattern DEPT_COUNT = Pattern.compile(HOME + COUNT_BODY);
  private static final Pattern DEPT_ROSTER = Pattern.compile(HOME + ROSTER_BODY);
  private static final String LEADER = "(?:负责人|部门负责人|主管|经理|主任)";
  private static final Pattern MANAGER_AFTER = Pattern.compile("(?:" + COMPANY + ")?" + UNIT
      + "(?:的)?" + WHEN + "(?:(?:是|由)?(?:谁|哪位)(?:在|来)?(?:负责|主管|管理)(?:的)?"
      + "|(?:的)?" + LEADER + "(?:现在|目前)?(?:是)?(?:谁|哪位)?|归谁管|谁管)");
  private static final Pattern MANAGER_BEFORE = Pattern.compile("(?:谁|哪位)(?:在|来|是)?(?:负责|主管|管理)(?:" + COMPANY + ")?" + UNIT);
  private static final Pattern WHO_IS = Pattern.compile("(?:谁|哪位)是(?:" + COMPANY + ")?" + UNIT + "(?:的)?" + LEADER);
  private static final Pattern PREFACE = Pattern.compile("^(?:你好|您好|那么|那(?=你|请|帮|我|现在|目前)|请问|我想(?:问一下|问问|知道)|"
      + "能不能|能否|可以帮我|麻烦(?:你)?|请(?:你)?|你(?:能)?帮我|帮我|你告诉我|告诉我|"
      + "查一下|查一查|查查|查询一下|查询|看看|列出|列一下|现在|目前|当前|"
      + "(?:你)?(?:能|可以)(?:识别|听清|听懂)(?:我说的话|我的话|我的声音)(?:吗|么)|"
      + "如果(?:你)?(?:能|可以)(?:识别|听清|听懂)(?:我说的话|我的话|我的声音))");

  public DirectoryQuestion {
    boolean scoped = kind == Kind.MANAGER || kind == Kind.DEPT_COUNT || kind == Kind.DEPT_ROSTER || kind == Kind.PERSON || kind == Kind.PERSON_ID;
    if (kind == null || (scoped && (department == null || department.isBlank() || department.length() > 208
        || department.chars().anyMatch(Character::isISOControl))) || (!scoped && department != null))
      throw new IllegalArgumentException("通讯录查询条件无效");
  }

  public static DirectoryQuestion person(String exactNameOrId) { return new DirectoryQuestion(Kind.PERSON, exactNameOrId); }

  /** Keep the existing serialized department slot readable for older prepared turns. */
  public String subject() { return department; }

  public static DirectoryQuestion parse(String prompt) {
    String text = queryText(prompt);
    var count = COUNT.matcher(text);
    if (count.matches()) return new DirectoryQuestion(count.group("names") == null ? Kind.COUNT : Kind.ROSTER, null);
    if (ROSTER.matcher(text).matches()) return new DirectoryQuestion(Kind.ROSTER, null);
    var departmentStats = departmentStats(text);
    if (departmentStats != null && !DirectoryRequestScope.unsupported(prompt)) {
      var home = DirectoryRequestScope.homeDepartment(prompt);
      if (home != null) return new DirectoryQuestion(departmentStats.kind(), home);
      // Punctuation removal is useful for recognizing the question, but must never invent an entity across clauses.
      if (prompt.contains(departmentStats.department())) return departmentStats;
    }
    for (var pattern : new Pattern[]{MANAGER_BEFORE, WHO_IS, MANAGER_AFTER}) {
      var manager = pattern.matcher(text);
      if (manager.matches()) {
        String unit = manager.group("unit");
        if (unit.startsWith("那") && !unit.contains("/")) unit = unit.substring(1);
        // Do not reinterpret an external company, customer, past period or staffing change as our current directory.
        if (unit.length() < 2 || !DirectoryRequestScope.currentManager(prompt, null)
            || unit.matches(".*(?:原来|如果|变更|设置|写一|为什么|为啥|是否|不是).*")
            || unit.startsWith("对方") || unit.startsWith("客户的") || unit.startsWith("供应商的")
            || unit.substring(unit.lastIndexOf('/') + 1).contains("公司")) return null;
        return new DirectoryQuestion(Kind.MANAGER, unit);
      }
    }
    return null;
  }

  static DirectoryQuestion departmentStats(String text) {
    var count = DEPT_COUNT.matcher(text);
    if (count.matches()) return new DirectoryQuestion(count.group("names") == null ? Kind.DEPT_COUNT : Kind.DEPT_ROSTER, count.group("unit"));
    var names = DEPT_ROSTER.matcher(text);
    return names.matches() ? new DirectoryQuestion(Kind.DEPT_ROSTER, names.group("unit")) : null;
  }

  /** Only decode after the caller has reauthorized the complete versioned reference. */
  public static DirectoryQuestion fromSourceKey(String id) {
    if (id == null || id.length() > 256) return null;
    int separator = id.lastIndexOf('#');
    if (separator < 1 || separator == id.length() - 1) return null;
    var key = id.substring(0, separator);
    if (key.equals("own-count")) return new DirectoryQuestion(Kind.OWN_COMPANY_COUNT, null);
    if (key.equals("own-roster")) return new DirectoryQuestion(Kind.OWN_COMPANY_ROSTER, null);
    if (key.equals("count")) return new DirectoryQuestion(Kind.COUNT, null);
    if (key.equals("roster")) return new DirectoryQuestion(Kind.ROSTER, null);
    int slash = key.indexOf('/');
    if (slash < 1) return null;
    Kind kind = switch (key.substring(0, slash)) {
      case "m" -> Kind.MANAGER;
      case "dc" -> Kind.DEPT_COUNT;
      case "dr" -> Kind.DEPT_ROSTER;
      case "p" -> Kind.PERSON;
      case "i" -> Kind.PERSON_ID;
      default -> null;
    };
    String name = key.substring(slash + 1);
    if (kind == null || name.isBlank() || name.length() > 208 || name.chars().anyMatch(Character::isISOControl)) return null;
    return new DirectoryQuestion(kind, name);
  }

  static boolean requestsPreviousNames(String prompt) {
    return NAMES_FOLLOWUP.matcher(queryText(prompt)).matches();
  }

  static String queryText(String prompt) {
    if (prompt == null || prompt.length() > 600) return "";
    String text = prompt.replaceAll("[\\s\\p{Z}，,。；;：:！？!?]+", "");
    var prefix = PREFACE.matcher(text);
    while (prefix.find()) {
      text = text.substring(prefix.end());
      prefix = PREFACE.matcher(text);
    }
    return text.replaceFirst("(?:目前|现在|当前|呢|呀|啊|吗|吧)+$", "");
  }
}
