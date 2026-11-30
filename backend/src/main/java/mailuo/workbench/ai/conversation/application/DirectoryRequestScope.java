package mailuo.workbench.ai.conversation.application;

import java.util.regex.Pattern;

/** The statistics supported by a current workplace-directory projection. Used after identifying a personnel question. */
public record DirectoryRequestScope(Area area, String department) {
  public enum Area { COMPANY, DEPARTMENT, UNSUPPORTED }
  private static final DirectoryRequestScope COMPANY = new DirectoryRequestScope(Area.COMPANY, "");
  private static final DirectoryRequestScope UNKNOWN_DEPARTMENT = new DirectoryRequestScope(Area.DEPARTMENT, "");
  private static final DirectoryRequestScope UNSUPPORTED = new DirectoryRequestScope(Area.UNSUPPORTED, "");

  private static final Pattern OTHER_TIME = Pattern.compile(
      "(?:\\d{2,4}|[二〇零一三四五六七八九]{2,4})\\s*[年/-]|[0-9一二三四五六七八九十]{1,3}\\s*(?:个月|年|天|周)(?:以?[前后]|以来)"
      + "|[去前今明上下本这当](?:个|一)?(?:年度?|财年|季度?|个月|月|星期|周)|昨天|昨日|明天|前天|以前|曾经|历史|往年|当时|从前|过去|去年底|年初|年末|年底|月初|月底"
      + "|(?:上|下|前|后)(?:一)?任|历任|原任|时任|曾任|原先|前不久|先前|当年"
      + "|(?:第[一二三四1-4]|[一二三四1-4])季度|(?:[0-9一二三四五六七八九十]+月)[0-9一二三四五六七八九十]+[日号]");
  private static final Pattern OTHER_DIMENSION = Pattern.compile(
      "薪[资水酬]|[年月底时]薪|工资|收入|薪酬|待遇|提成|绩效|奖金|[男女]性?|年龄|岁|工龄|学历|职称|职级|职等|岗位|职位|职务"
      + "|兼职|兼任|借调|外包|外派|临时工|实习|试用|转正|离职|退休|入职|新招|调入|打卡|当班|值班|实际到岗|现场在岗|考勤|出勤|请假|休假|在编|编制"
      + "|工程师|设计师|会计师?|程序员|销售员|经理|主管|负责人|总监|组长|专员|技术员|助理"
      + "|项目组成员|项目成员|客户(?:公司|单位|那边|方)|供应商|对方|别的公司|其他公司|哪家公司的"
      + "|(?:下属|下辖|下级|子)(?:部门|单位|公司)|各(?:个)?部门|按(?:部门|岗位|人数)|(?:及|和|包含|包括|连同)(?:其)?下属"
      + "|占比|比例|分布|排行|平均|中位数|同比|环比|增长|减少|新增|增减|流失|[超高低]于|超过|以上|以下|之间|筛选"
      + "|(?:负责|参与|参加|报名|持有|取得|具备|满足|符合|完成|尚未|来自).{1,30}的(?:人|员工|人员|同事)"
      + "|(?:多少|几个|哪些)(?:个)?部门|排除|不含|不包括|除[^，。？！；]{1,80}?(?:之外|以外|除外)");
  private static final Pattern OTHER_TASK = Pattern.compile("翻译|复述|改写|润色|仿写|假设|假如|修改|删除|解雇|解聘|移除|调岗|转岗");
  private static final Pattern EXTERNAL = Pattern.compile("对方|其他公司|其它公司|别的公司|他(?:们)?公司|客户(?:的|公司|那边|方)|供应商(?:的|公司|那边|方)|友商|合作方|甲方|乙方|子公司|母公司|分公司");
  private static final Pattern COMPANY_SCOPE = Pattern.compile("公司|集团|单位");
  private static final Pattern CLAUSE = Pattern.compile("[\\s，。？！；：、,:;!?]");
  private static final Pattern INTERNAL_PREFIX = Pattern.compile("(?:这会儿|眼下|此刻|现下|我们|咱们|咱|本|全|整个|总|自己|所在|谁是|谁负责|哪位负责|谁管理|请查|查查|统计|看看|看下|报一下|列出|列举|关于|目前|当前|现在|给|对|在|按|把|将)$");
  private static final Pattern APPOINTMENT = Pattern.compile("拟任|候任|接替|继任|委任|任命|调任|换成|改成|改为|更换");
  private static final Pattern LIMIT = Pattern.compile("(?:(?:只|仅)(?:限(?:于)?|统计|算|看|考虑)|限于|限定(?:在|为)|范围(?:(?:是|为)|限于)|专指|特指|仅就|单看)"
      + "\\s*[「“《\"]?(?<unit>[\\p{L}\\d·&（）()／/\\-]{1,120}?(?:事业部|中心|办公室|部门|部|组|处|科)(?:（[A-Za-z0-9_-]{1,48}）)?)"
      + "(?=[」”》\"\\s，。？！；：、,:;!?]|的|里|内|现|目|员|职|人|共|有|$)");
  // Keep the literal argument of the documented main-department dimension separate from the meeting preamble.
  private static final Pattern HOME_UNIT = Pattern.compile(
      "(?:主归属|主要归属)(?:部门)?(?:是|为|在|于)?\\s*[「“《\"]?(?<unit>[\\p{L}\\d·&（）()／/\\-]{1,120}?(?:事业部|办公室|中心|部门|部|处|科|组))"
          + "(?=[」”》\"\\s，。？！；：、,:;!?]|的|里|内|现|目|员|职|人|共|有|$)");

  static String homeDepartment(String prompt) {
    var match = HOME_UNIT.matcher(prompt);
    if (!match.find()) return null;
    // "按主归属告诉我市场部…" embeds an ordinary request verb between the dimension and its argument.
    // Apply the same front-of-question vocabulary here before the authorized department lookup.
    String department = DirectoryQuestion.queryText(match.group("unit"));
    return match.find() || department.isBlank() ? null : department;
  }

  private static final Pattern LIMIT_WORD = Pattern.compile("(?:只|仅)(?:限|统计|看|要|算|考虑)|限于|限定(?:在|为)|排除|除外");
  private static final Pattern MULTIPLE_DEPARTMENTS = Pattern.compile("(?:部|科|处|组|中心|办公室)(?:门)?\\s*(?:和|与|及|、)\\s*[^，。？！；：、\\s]{1,40}?(?:部|科|处|组|中心|办公室)");
  private static final Pattern QUALIFIED_STAFF = Pattern.compile("的(?:在职|在岗|现有)?(?:员工|职工|同事|人员|人(?!数|头)|有几|有多少)");
  private static final Pattern WORKPLACE_QUALIFIER = Pattern.compile("(?:公司|集团|单位|全司|部门|部|处|科|组|中心|办公室|目前|现在|现有|所有|全部|全体|在职|在岗|可见|我们|咱们)$");
  private static final Pattern COMPANY_STAFF = Pattern.compile("(?:公司|全司|单位|集团)(?<between>[^\\s，。？！；：、,:;!?]{1,26}?)(?:员工|职工|同事|人员)");
  private static final Pattern UNFILTERED = Pattern.compile("(?:(?:[的里内中有共]|现有|现在|目前|今天|当前|共有|总共|总计|合计|一共|在职|在岗|可见|几|多少|名|位|个|那些|哪些|全体|全部|所有))*");
  private static final Pattern DEPARTMENT_WORD = Pattern.compile("部门|事业部|办公室|中心|[\\p{L}][处科组]|[\\p{L}](?<![全内外局])部");
  private static final Pattern UNSPECIFIED = Pattern.compile("(?:我们|咱们|我|本|上面|前面|这个|那个|该|本次|上述|刚才的)?(?:部门|组|中心)|(?:我们|咱们|我|本|这|那)部");
  private static final Pattern EMPLOYEES = Pattern.compile("公司|单位|全司|全体|全员|同事|职工|员工|在职人员|在岗人员|花名册|人头|每人|每位|一人一|我们|咱们");

  static boolean unsupported(String prompt) {
    return unsupportedMeasure(prompt) || externalOrganization(prompt);
  }

  private static boolean unsupportedMeasure(String prompt) {
    return prompt==null || prompt.isBlank() || OTHER_TIME.matcher(prompt).find()
        || OTHER_DIMENSION.matcher(prompt).find() || OTHER_TASK.matcher(prompt).find();
  }

  public static boolean currentManager(String prompt, String proposedDepartment) {
    return prompt != null && !prompt.isBlank() && !OTHER_TIME.matcher(prompt).find()
        && !OTHER_TASK.matcher(prompt).find() && !externalOrganization(prompt)
        && !APPOINTMENT.matcher(prompt).find()
        && (proposedDepartment == null || proposedDepartment.isBlank() || prompt.contains(proposedDepartment));
  }

  private static boolean externalOrganization(String prompt) {
    if (EXTERNAL.matcher(prompt).find()) return true;
    var companies = COMPANY_SCOPE.matcher(prompt);
    while (companies.find()) {
      var clauses = CLAUSE.split(prompt.substring(0, companies.start()), -1);
      String before = DirectoryQuestion.queryText(clauses[clauses.length-1]);
      if (!before.isEmpty() && !INTERNAL_PREFIX.matcher(before).find()) return true;
    }
    return false;
  }

  /** Model-declared filters must be fully represented by the actual current-roster query. */
  public static boolean acceptsDeclaredCondition(String clause,String department,String condition) {
    if (condition==null || condition.isBlank() || clause==null || !clause.contains(condition)) return false;
    var scope=forStatistics(clause,department,(department==null || department.isBlank()) && hasAmbiguousEmployer(clause));
    if (scope.area()==Area.UNSUPPORTED) return false;
    String value=condition.strip();
    boolean hasDepartment=scope.area()==Area.DEPARTMENT && !scope.department().isBlank() && value.contains(scope.department());
    if (hasDepartment) value=value.replace(scope.department(),"");
    var fields=java.util.regex.Pattern.compile("主要归属部门|主归属部门|主要归属|主归属|当前|现在|目前|现有|在职|在岗");
    if (!hasDepartment && !fields.matcher(value).find()) return false;
    value=fields.matcher(value).replaceAll("");
    // Only connecting words may remain. A second field, negation, inclusive child department, or
    // date must survive this normalization and prevent execution of an unfiltered query.
    return value.matches("(?:(?:仅按|按|统计|计算|算|限定为|为|是|于|属于|的|本部门|部门|员工|人员)|[\\s「」“”《》，,])*");
  }

  static boolean hasAmbiguousEmployer(String clause) {
    return companyScopeCandidate(clause) && forStatistics(clause,"",true).area()==Area.COMPANY;
  }

  private static boolean companyScopeCandidate(String clause) {
    return !unsupportedMeasure(clause) && !EXTERNAL.matcher(clause).find() && externalOrganization(clause);
  }

  public static DirectoryRequestScope forStatistics(String prompt, String proposedDepartment) {
    return forStatistics(prompt,proposedDepartment,false);
  }

  static DirectoryRequestScope forStatistics(String prompt,String proposedDepartment,boolean ownEmployer) {
    // When the caller explicitly limits the answer to its own directory, a reporting preamble
    // does not change that population. External parties, dates and workforce filters still apply.
    if (unsupportedMeasure(prompt) || EXTERNAL.matcher(prompt).find() || !ownEmployer && externalOrganization(prompt))
      return UNSUPPORTED;
    String department = proposedDepartment == null ? "" : proposedDepartment.strip();
    if (MULTIPLE_DEPARTMENTS.matcher(prompt).find()) return UNSUPPORTED;
    String home = homeDepartment(prompt);
    if (home != null) {
      if (!department.isEmpty() && !department.equals(home) && home.endsWith(department)) {
        String operator=home.substring(0,home.length()-department.length());
        if (operator.matches("统计|查询|核对|计算")) home=department;
      }
      if (!department.isEmpty() && !department.equals(home) && prompt.contains(department)
          && !department.endsWith(home)) return UNSUPPORTED;
      department = home;
    }
    var qualified = QUALIFIED_STAFF.matcher(prompt);
    while (qualified.find()) {
      String before = prompt.substring(0,qualified.start()).stripTrailing();
      if (!WORKPLACE_QUALIFIER.matcher(before).find() && !unfilteredCompanyPrefix(before)
          && (department.isEmpty() || !before.endsWith(department)))
        return UNSUPPORTED;
    }
    var limited = LIMIT.matcher(prompt);
    if (limited.find()) {
      String unit = limited.group("unit");
      if (limited.find() || (!department.isEmpty() && !unit.equals(department))) return UNSUPPORTED;
      return named(unit);
    }
    if (!department.isEmpty()) {
      if (!prompt.contains(department) || department.length() > 208) return UNSUPPORTED;
      return named(department);
    }
    var parsed = DirectoryQuestion.departmentStats(DirectoryQuestion.queryText(prompt));
    if (parsed != null) return named(parsed.department());
    if (LIMIT_WORD.matcher(prompt).find()) return UNSUPPORTED;
    if (DEPARTMENT_WORD.matcher(prompt).find()) return UNKNOWN_DEPARTMENT;
    var staff = COMPANY_STAFF.matcher(prompt);
    if (staff.find() && !UNFILTERED.matcher(staff.group("between")).matches()) return UNSUPPORTED;
    return EMPLOYEES.matcher(prompt).find() ? COMPANY : UNSUPPORTED;
  }

  private static boolean unfilteredCompanyPrefix(String prefix) {
    var company=COMPANY_SCOPE.matcher(prefix);
    int end=-1;
    while (company.find()) end=company.end();
    return end>=0 && UNFILTERED.matcher(prefix.substring(end)).matches();
  }

  private static DirectoryRequestScope named(String name) {
    return UNSPECIFIED.matcher(name).matches() ? UNKNOWN_DEPARTMENT : new DirectoryRequestScope(Area.DEPARTMENT, name);
  }
}
