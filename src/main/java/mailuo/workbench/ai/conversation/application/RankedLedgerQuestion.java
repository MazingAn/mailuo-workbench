package mailuo.workbench.ai.conversation.application;

import java.util.regex.Pattern;
import mailuo.workbench.ai.conversation.api.ResourceContext.Ref;
import mailuo.workbench.ai.conversation.application.TurnIntent.Capability;

/** Read-only ledger tools. The interpreter chooses the tool; these checks only reject incompatible scopes. */
enum RankedLedgerQuestion {
  PROJECT(Capability.LATEST_ACTIVITY, new Ref("PROJECT_ACTIVITY_AMOUNT", "latest"), "最近执行的项目"),
  CONTRACT(Capability.HIGHEST_CONTRACT, new Ref("CONTRACT_AMOUNT_RANK", "maximum"), "公司最大金额合同");

  final Capability capability;
  final Ref source;
  final String title;
  RankedLedgerQuestion(Capability capability, Ref source, String title) {
    this.capability = capability;
    this.source = source;
    this.title = title;
  }

  private static final Pattern PROJECT_ROW = Pattern.compile("项目|工程(?!合同|协议)");
  private static final Pattern MAX = Pattern.compile("最大|最高|最多|最贵|最值钱|最大宗|居首|排(?:在|名)?第[一1]|排(?:在)?首位|头一[份笔单]|数额头名|从高(?:往|到)低(?:排|排序)|按降序(?:排|排序)?");
  private static final Pattern EXTRA_REQUEST = Pattern.compile("谁负责|谁经办|多少人|人数|名单|进度如何|进度怎么样|什么阶段|什么时候|签订日期|哪天|哪年|总共多少[份笔单]|平均|最小|最低|客户有哪|有哪些客户");
  private static final Pattern RESTRICTED = Pattern.compile("数量|件数|笔数|签约次数|面积|单价|工期|完成率|合同最多|签得最多|最近(?:完成|结项|上线|验收)|个人|我自己|我负责|我经办|(?<![咱我])我(?:最近|上次|刚|做|干|手上)|部门|事业部|子公司|分公司|供应商|员工|本周|上周|本月|上月|今年|去年|季度|[零〇一二三四五六七八九十0-9]{2,}年|只[看算查]|仅[看限]|排除|不含|不算|截止|截至|草稿中|美元|人民币的|含税|未税|预算|成本|利润|盈利|回款|发票|应收|实收|最早|最低|最小|立项|建档|新建|刚建|批准|归档|撤销|删除|修改|改为|设置|保存|假设|翻译|复述|举例|写一|拟一|解释|不要|不查|别查|如果|假如|第一[二三]|前[两二三四五六七八九十\\d]|《|「|“");

  boolean fitsScope(String text) {
    if (this == CONTRACT) {
      String period = ContractRegisterQuestion.rankingPeriod(text);
      if (period == null) return false;
      if (!period.isEmpty()) text = ContractRegisterQuestion.withoutRankingPeriod(text);
    }
    if (RESTRICTED.matcher(text.replaceAll("(?:告诉|帮|给|替|向)我", "")).find() || EXTRA_REQUEST.matcher(text).find()) return false;
    if (this == CONTRACT && (PROJECT_ROW.matcher(text).find() || text.matches("(?s).*(?:这份|该|这个)合同(?:下|里|中).*"))) return false;
    if (this == PROJECT && MAX.matcher(text).find()) return false;
    return true;
  }
}
