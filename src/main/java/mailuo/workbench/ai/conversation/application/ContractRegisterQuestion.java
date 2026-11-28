package mailuo.workbench.ai.conversation.application;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.regex.Pattern;
import mailuo.workbench.ai.conversation.api.ResourceContext.Summary;
import mailuo.workbench.platform.identity.api.Actor;

/** One selector and its requested columns. A price offered as an alternative belongs to the same selection. */
public record ContractRegisterQuestion(boolean price, boolean profit, String period, ContractCustomer customer, boolean projects) {
  public ContractRegisterQuestion(boolean price, boolean profit, String period) { this(price, profit, period, null, false); }
  public ContractRegisterQuestion(boolean price, boolean profit) { this(price, profit, ""); }
  public ContractRegisterQuestion {
    if (period == null || !period.isEmpty() && !period.matches("[1-9]\\d{3}(?:-(?:0[1-9]|1[0-2]))?"))
      throw new IllegalArgumentException("合同签订期间无效");
  }

  private static final Pattern CALENDAR = Pattern.compile("(?<!\\d)([1-9]\\d{3})年(?:([01]?\\d)月份?)?");
  private record Scope(String period, String remaining) {}

  private static Scope scope(String text) {
    var calendar = CALENDAR.matcher(text);
    if (!calendar.find()) return new Scope("", text);
    var before = text.substring(0, calendar.start());
    var after = text.substring(calendar.end());
    if (after.matches("(?s)^(?:以前|之前|以来|以后|之后|起|至|到|上半年|下半年|第?[一二三四1-4]季度|\\d+日|\\d+号).*")
        || before.matches("(?s).*(?:截至|早于|晚于|不含|除去|排除|除|不看)$")
        || (RECENT.matcher(before).find() && before.contains("合同")
            && !before.matches("(?s).*(?:只看|仅看|限于|限在|限定在|范围是|限制为|只查|限定为)$"))) return null;
    var period = calendar.group(1);
    if (calendar.group(2) != null) {
      int month = Integer.parseInt(calendar.group(2));
      if (month < 1 || month > 12) return null;
      period += "-%02d".formatted(month);
    }
    return calendar.find() ? null : new Scope(period, before + after);
  }

  public LocalDate fromInclusive() {
    if (period.isEmpty()) return null;
    return period.length() == 4 ? LocalDate.of(Integer.parseInt(period), 1, 1) : YearMonth.parse(period).atDay(1);
  }
  public LocalDate throughInclusive() {
    if (period.isEmpty()) return null;
    return period.length() == 4 ? LocalDate.of(Integer.parseInt(period), 12, 31) : YearMonth.parse(period).atEndOfMonth();
  }
  public String periodLabel() {
    if (period.isEmpty()) return "";
    var start = fromInclusive();
    return start.getYear() + "年" + (period.length() == 4 ? "" : start.getMonthValue() + "月");
  }
  public static boolean supportedCondition(String prompt, String condition) {
    var full = scope(prompt);
    var filter = scope(condition);
    return full != null && filter != null && !full.period.isEmpty() && full.period.equals(filter.period)
        && filter.remaining.replaceAll("合同|签订|签署|签约|签|只看|仅看|限于|限定|期间|在|于|的|\\s", "").isEmpty();
  }

  // A date in a ranking is usable only if the wording binds it to signing, not to delivery or payment.
  static String rankingPeriod(String text) {
    var dates = CALENDAR.matcher(text);
    if (!dates.find()) return "";
    var parsed = scope(text);
    if (parsed == null) return null;
    String before = text.substring(0,dates.start()), after = text.substring(dates.end());
    boolean signingDate = after.matches("(?s)^\\s*(?:所|内|里|期间|之内|之中|的)*签(?:署|订|约|下|过|的|了).*")
        || before.matches("(?s).*签(?:署|订|约)(?:日期|时间|期间)?(?:落在|为|在|是|于)?\\s*$");
    return signingDate ? parsed.period() : null;
  }

  static String withoutRankingPeriod(String text) { return CALENDAR.matcher(text).replaceFirst(""); }

  public static boolean supportedRankingCondition(String text, String condition) {
    String period = rankingPeriod(text);
    return period != null && !period.isEmpty() && supportedCondition(text,condition);
  }

  public static final String SOURCE = "CONTRACT_REGISTER_QUERY";
  public interface Answers {
    Summary answer(Actor actor, ContractRegisterQuestion query);
    default java.util.Optional<String> singleContract(Actor actor, String evidenceId) { return java.util.Optional.empty(); }
  }

  private static final Pattern RECENT = Pattern.compile("最近|最新|最后|刚刚|刚签|新近|新签|上一(?:份|单|笔)|(?:时间|日期).{0,3}最晚");
  private static final Pattern PRICE = Pattern.compile("多少钱|价格|金额|总价|价款|合同价|造价|报价|签约价|合同额|签了多少钱|值多少钱|卖了多少|卖多少|卖价");
  private static final Pattern PROFIT = Pattern.compile("盈利|赢利|利润|毛利|净利|赚|挣");
  private static final String REGISTER_FIELD = "(?:名称|名字|编号|" + PRICE.pattern() + "|" + PROFIT.pattern() + ")";
  private static final Pattern FIELD_LIST = Pattern.compile(REGISTER_FIELD + "(?:\\s*(?:和|与|以及|及|、)\\s*" + REGISTER_FIELD + ")+");
  // A local fast path only consumes the vocabulary of this read operation. Other clauses go through the planner.
  private static final String[] WORDS = (
      "你跟我|你给我|我们|咱们|公司|本司|单位|咱|本|我|你|请问|请|麻烦|帮忙|帮|跟|给|想知道|想了解|想问|想|"
      + "说不出来|说出来|说一下|说说|说|告诉|查一下|查查|查|看一下|看看|看|核对|能不能|能否|可不可以|可以|"
      + "最近|最新|最后|刚刚|刚|新近|新签|时间最晚|签订|签署|签约|签下|签过|签|达成|"
      + "合同价格|合同价款|合同额|合同价|合同|单子|订单|这一|这|它|那个|那|哪|什么|叫什么|叫什么名字|名称|名字|编号|"
      + "盈利|赢利|利润|毛利|净利|赚|挣|总价|价格|金额|价款|造价|报价|多少钱|多少|钱|值|卖|"
      + "如果|假如|实在|至少|或者|不方便|不清楚|无法|不出|不能|的话|也行|也可以|就行|就|"
      + "只看|仅看|限于|限定在|限定|只查|请报|报|目前|现在|到底|究竟|分别|一|这笔|那笔|笔|份|单|个|的|是|有|了|到|也|还|不|行|呢|嘛|吗|啊|呀|吧|和|及").split("\\|");
  private static final Pattern OTHER_SCOPE = Pattern.compile(
      "客户|项目|部门|市场部|供应商|甲方|乙方|和.{1,30}签|跟(?!我).{1,30}签|与.{1,30}签|给(?!我).{1,30}签|"
      + "上月|本月|今年|去年|季度|本周|上周|[0-9零〇一二三四五六七八九十]{2,}年|"
      + "我个人|我负责|我经办|我们部门|草稿|审批|作废|终止|履约|开票|付款|到账|收款|回款|成本明细|税率|交付|验收|更新|修改|录入|登记时间|上传|"
      + "多少份|哪几|几份|多份|前[一二三四五六七八九十\\d]|[两二三四五六七八九十\\d]+份|最高|最多|最低|排名|最大的|最赚钱|"
      + "假设|翻译|润色|改写|复述|示例|举例|写信|邮件|通知|删除|更改|设为|保存|新建|不要查|别查|不用查|《|「|“");

  public static ContractRegisterQuestion local(String text) {
    if (!selectsContract(text)) return null;
    var selection = scope(text);
    if (selection == null || outsideCompanyRegister(selection.remaining) || !covered(selection.remaining)) return null;
    return fields(text).inPeriod(selection.period);
  }

  // A phrase may start with overlapping tokens, e.g. 报价格 can mean 报 + 价格.
  private static boolean covered(String text) {
    if (text.length() > 1200) return false;
    var boundary = new boolean[text.length() + 1];
    boundary[0] = true;
    for (int i = 0; i < text.length(); i++) {
      if (!boundary[i]) continue;
      char c = text.charAt(i);
      if (Character.isWhitespace(c) || "，,。？?！!、：:".indexOf(c) >= 0) boundary[i + 1] = true;
      else for (var word : WORDS) if (text.startsWith(word, i)) boundary[i + word.length()] = true;
    }
    return boundary[text.length()];
  }

  private static boolean outsideCompanyRegister(String text) {
    if (OTHER_SCOPE.matcher(text).find()) return true;
    var company = text.replaceAll("我们公司|咱们公司|咱公司|本公司|全公司|我们这家公司|查公司|看公司|问公司", "本司");
    return company.matches("(?s).*[\\p{IsHan}a-zA-Z0-9]{2,}(?:集团|有限公司|公司).*");
  }

  // A recipient of the employee's own report is not a counterparty. Only omit self-contained
  // speech and presentation clauses. A clause with a business predicate or filter remains intact.
  private static final Pattern REPORT_TO = Pattern.compile(
      "^(?:我|我们)(?:要|想|需要|准备|打算)?(?:给|向|跟|和|对)([\\p{IsHan}A-Za-z0-9·]{1,28}?)(?:汇报|说|报告|说明|同步|通报|讲|报)(?:一声|一下|一遍|下|情况|进展)?$");
  private static final Pattern OUTPUT_ONLY = Pattern.compile(
      "^(?:只|仅)?(?:报|说|列|答|回答|说明|告诉我)(?:上面|上述|这|那)(?:几|[一二两三四五六七八九十0-9]+)(?:个字段|项|个问题|点)(?:即可|就行了?|就够了?|就好|便可)?$");

  private static String readClauses(String text) {
    return java.util.Arrays.stream(text.split("[，,；;。？！?!]+")).map(String::strip)
        .filter(clause -> {
          var reporting = REPORT_TO.matcher(clause);
          if (!reporting.matches()) return !OUTPUT_ONLY.matcher(clause).matches();
          return reporting.group(1).matches(".*(?:签|合同额|只看|不含|截至|仅限|经办|负责|删除|变更|[0-9]年).*");
        }).collect(java.util.stream.Collectors.joining("，"));
  }

  // Semantic plans have a typed ordering and verified literal arguments. Reject conflicting
  // comparators and unsupported filters without parsing the employee's delivery wording again.
  static boolean acceptsSemanticOrder(String orderText,String clause,String subject,ContractRegisterQuestion query) {
    if (orderText==null || query==null || clause==null || !clause.contains(orderText)) return false;
    String body=subject.isBlank()?clause:clause.replace(subject,"");
    if (body.matches("(?s).*(?:最早(?:签|的|一)|最先签|签订.{0,6}从早到晚).*")
        || body.matches("(?s).*(?:按|以|根据)(?:实际|最后|合同)?(?:金额|总价|交付|验收|回款|开票|付款|录入|上传|生效)(?:日(?:期)?|时间|先后|大小|为准)?[^，,。；;！？!?]{0,8}(?:排|降序|升序|倒序|最晚|最新|最后|最早|最大|最小).*")
        || orderText.matches("(?s).*(?:最早|最先|从早到晚|最初|金额最|按金额|验收|交付|付款|回款|生效|开票|录入|上传|登记时间).*")) return false;
    var dates=CALENDAR.matcher(body);
    if (dates.find()) {
      String period=dates.group(1);
      if (dates.group(2)!=null) period+="-%02d".formatted(Integer.parseInt(dates.group(2)));
      if (!period.equals(query.period()) || dates.find()) return false;
    } else if (!query.period().isBlank()) return false;
    return !body.matches("(?s).*(?:截至|早于|晚于|排除|不含|去年|今年|本季度|上季度|上月|本月|上周|本周|第[二三四五六七八九十2-9]份|前[两二三四五六七八九十2-9]+份).*");
  }

  static ContractRegisterQuestion interpreted(String text, ContractRegisterQuestion columns) {
    if (!selectsContract(text)) return null;
    text = readClauses(text);
    var selection = scope(text);
    if (selection == null || outsideCompanyRegister(selection.remaining)) return null;
    if (columns != null) return columns.inPeriod(selection.period);
    // Recheck the scope even when the model omitted a customer or other filtering condition.
    String phrasing = selection.remaining.replaceAll("(?:(?:劳驾|想请教|有空的话|能劳烦|我比较关心|我好奇|烦请|请帮忙|对了|可否|报一下|报给我|给我讲讲|给我报个数|方便的话|查阅|告知|顺手|翻一下|翻一翻|台账里|咱家|手头|哪一张|张|刚落笔|落笔|落款|签字))", "");
    return covered(phrasing) ? fields(text).inPeriod(selection.period) : null;
  }

  static ContractRegisterQuestion continuation(String text) {
    if (OTHER_SCOPE.matcher(text).find() || RECENT.matcher(text).find() || !covered(text)) return null;
    var query = fields(text);
    return query.price || query.profit ? query : null;
  }

  static ContractRegisterQuestion forCustomer(String text, String literal, ContractRegisterQuestion columns) {
    if (literal == null || literal.isBlank() || !text.contains(literal)) return null;
    var remainder = text.replace(literal, "").replaceAll("归口单位|所属单位|所在单位|本人名下|个人名下|以个人名义|作为联系人|这个客户|这位客户|客户", "");
    var selection = scope(remainder);
    if (selection == null) return null;
    // The selected capability supplies the order and record type. Keep unsupported filters and mutations out.
    var qualifiers = selection.remaining.replaceAll("跟(?=刚|最|签|那)|与(?=刚|最|签|那)|和(?=刚|最|签|那)|《》|「」|“”", "");
    // A conjunction inside the requested columns cannot introduce a second contracting party.
    if (outsideCompanyRegister(FIELD_LIST.matcher(qualifiers).replaceAll(" "))) return null;
    var fields = fields(text);
    return new ContractRegisterQuestion(fields.price || columns != null && columns.price,
        fields.profit || columns != null && columns.profit, selection.period);
  }

  /** A bound customer, a signing-order request and a requested field form one executable query. */
  static ContractRegisterQuestion selectionForMention(String text, String literal) {
    if (!RECENT.matcher(text).find() || !(text.contains("合同") || text.contains("签") && text.contains("单"))
        || text.matches("(?s).*(?:汇总|合计|共计|一共|多少笔|几单|有几份|列举|另一|对比|比较|质保|违约|折扣|税率|计划|费用|明细|谁签|谁经办|谁跟进|建议|解释为什么|写一|编写|草拟|发给|转给|转述|不查|不是|并非|不含|排除|不算).*"))
      return null;
    int at = text.indexOf(literal);
    if (at < 0 || !literalBoundary(text.substring(0, at), text.substring(at + literal.length()))) return null;
    return forCustomer(text, literal, null);
  }

  // A phonetic span embedded in a longer, unrecognized name is not the argument of the signing query.
  private static boolean literalBoundary(String before, String after) {
    boolean left = before.isEmpty() || before.matches("(?s).*(?:[\\s，,。？?：:“「《]|客户|和|与|跟|给|找|对|查|查下|查一下|一下|请问|核对|关于|看看|查查|讲讲|说说)$");
    boolean right = after.isEmpty() || after.matches("(?s)^(?:[\\s，,。？?：:”」》]|的|这|那|名下|个人|本人|所|刚|签|最|客户|今年|去年|在|及|和|于|有).*");
    return left && right;
  }

  // Displaying an existing field is read-only even when phrased as “把…告诉我”.
  private static final Pattern DISPLAY_FIELDS = Pattern.compile(
      "(?:请?把|请?将)(?:这个|该|当前|的|项目|合同|名称|名字|名|编号|进度|状态|阶段|和|与|及|、|\\s){1,40}"
      + "(?:告诉我|报给我|给我看|列给我|列出来|列出|展示|显示|说一下|说出来)");

  static boolean projectFollowup(String question) {
    return question.length() <= 240 && question.contains("项目")
        && question.matches("(?s).*(?:对应|关联|承接|挂|落在|落到|归哪|属于|接着看).*")
        && !DISPLAY_FIELDS.matcher(question).replaceAll("").matches("(?s).*(?:客户|其他|另一|所有|另一个|哪个客户|预算|成本|发票|负责人|交付期限|明细|解绑|绑定|把|将(?:这|该|此|合同|项目)|请将|取消|改成|改为|修改|设置|创建|写入|新增|加到|帮我关联|请关联|确认关联到|归档|假设|如果|翻译|复述|转述|为什么|怎样操作|怎么关联|如何关联|能否关联|可不可以关联|可以关联|应当关联|要关联|建议|适合|比较好|最好|请教|教程|解释|教学).*");
  }

  static boolean simpleCustomerSelection(String text, String literal) {
    return !literal.isBlank() && text.contains(literal) && local(text.replace(literal, "")) != null;
  }

  static ContractCustomer.Role customerRole(String prompt) {
    if (prompt.matches("(?s).*(?:作为联系人|联系人所在单位|在其担任联系人的).*")) return ContractCustomer.Role.COMPANY_CONTACT;
    if (prompt.matches("(?s).*(?:归口单位|所属单位|所在单位).*")) return ContractCustomer.Role.AFFILIATED_COMPANY;
    if (prompt.matches("(?s).*(?:个人名下|本人名下|以个人名义|本人签|个人签|只查本人|只查个人).*")) return ContractCustomer.Role.DIRECT;
    return ContractCustomer.Role.REGISTERED_OR_AFFILIATED;
  }

  ContractRegisterQuestion bound(ContractCustomer identity) { return new ContractRegisterQuestion(price, profit, period, identity, projects); }
  ContractRegisterQuestion withProjects() { return new ContractRegisterQuestion(price, profit, period, customer, true); }

  private static boolean selectsContract(String text) {
    return text != null && text.length() <= 1200 && text.contains("合同") && RECENT.matcher(text).find();
  }

  private static ContractRegisterQuestion fields(String text) {
    return new ContractRegisterQuestion(PRICE.matcher(text).find(), PROFIT.matcher(text).find());
  }

  static boolean sameSelection(String left, String right) {
    var a = left.split("#", -1);
    var b = right.split("#", -1);
    return a.length == 3 && b.length == 3 && a[1].equals(b[1]);
  }

  ContractRegisterQuestion inPeriod(String value) { return new ContractRegisterQuestion(price, profit, value, customer, projects); }

  public String key() {
    var fields = price ? (profit ? "both" : "price") : (profit ? "profit" : "header");
    String base = (projects ? "projects+" : "") + (period.isEmpty() ? fields : fields + "/" + period);
    return customer == null ? base : base + "~" + customer.key();
  }

  public static ContractRegisterQuestion fromKey(String key) {
    if (key == null || key.length() > 512) return null;
    var scope = key.split("~", -1);
    if (scope.length != 1 && scope.length != 4) return null;
    boolean linked = scope[0].startsWith("projects+");
    var parts = (linked ? scope[0].substring("projects+".length()) : scope[0]).split("/", -1);
    if (parts.length > 2 || parts.length == 2 && !parts[1].matches("[1-9]\\d{3}(?:-(?:0[1-9]|1[0-2]))?")) return null;
    var fields = switch (parts[0]) {
      case "header" -> new ContractRegisterQuestion(false, false);
      case "price" -> new ContractRegisterQuestion(true, false);
      case "profit" -> new ContractRegisterQuestion(false, true);
      case "both" -> new ContractRegisterQuestion(true, true);
      default -> null;
    };
    if (fields == null) return null;
    if (parts.length == 2) fields = fields.inPeriod(parts[1]);
    if (scope.length == 4) {
      try { fields = fields.bound(ContractCustomer.decode(scope[1], scope[2], scope[3])); }
      catch (IllegalArgumentException invalid) { return null; }
    }
    return linked ? fields.withProjects() : fields;
  }
}
