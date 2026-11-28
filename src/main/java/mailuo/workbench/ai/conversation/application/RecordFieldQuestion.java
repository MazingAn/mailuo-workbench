package mailuo.workbench.ai.conversation.application;

import java.util.Optional;
import java.util.regex.Pattern;
import mailuo.workbench.ai.conversation.api.RecordField;
import mailuo.workbench.ai.conversation.api.ResourceContext.Label;
import mailuo.workbench.ai.conversation.api.ResourceContext.Summary;

/** Recognizes a bounded field predicate only after the actual record has been identified. */
final class RecordFieldQuestion {
  private RecordFieldQuestion() {}
  private static final Pattern INDICATOR = Pattern.compile("完成|进度|百分|阻塞|卡住|卡在|受阻|堵在|付款|付钱|款");
  private static final Pattern LEAD = Pattern.compile("^(?:(?:请问|麻烦|请|帮我|替我|再|只|告诉我|查一查|核对一下|核对|确认一下|查一下|查看|说一下|报一下|给我|看看|"
      + "到目前为止|目前|当前|现在|这会儿|眼下|已经|实际登记的|登记的|记录的|那边|关于|档案里|记录里|这份|这项|这个|该|本|它|这个项目|这份合同|的))+");
  private static final Pattern PROGRESS = Pattern.compile("(?:完成(?:了|到)?(?:百分之多少|多少[%％]|多少百分比)|"
      + "(?:完成率|完成比例|完成百分比|进度百分比|完成进度|进度比例|项目进度|进度)(?:现在|目前|当前)?(?:为|是|有|到了?|达到)?"
      + "(?:百分之多少|多少(?:[%％]|百分比)?)|完成率|完成百分比)");
  private static final String STAGE = "(?:工序|阶段|步骤|环节|节点)";
  private static final Pattern BLOCK = Pattern.compile("(?:(?:还|正|仍)?(?:卡|堵|受阻)(?:住)?(?:在)?(?:了)?哪(?:一)?(?:个|道|项|步|里)?"
      + STAGE + "?|哪(?:一)?(?:个|道|项)?" + STAGE + "(?:还|正|仍)?(?:在|被|处于)?(?:阻塞|卡住|受阻)|"
      + "(?:被|处于)?(?:阻塞|受阻|卡住)(?:的)?" + STAGE + "(?:是|有)?(?:哪个|哪道|哪些)?|阻塞点(?:是|在)?哪(?:里|儿)?)");
  private static final Pattern NOTE = Pattern.compile("(?:(?:该|这个|这道)?(?:阻塞|卡住|受阻)(?:的)?(?:原因|说明|备注)|"
      + "(?:登记|记录|档案)(?:的|里|上|中)?(?:原因|说明|备注)|(?:原始|实际)?(?:记录|说明|备注))"
      + "(?:是(?:什么|怎么写的)|为(?:什么)|怎么(?:说|写|记)(?:的)?|是什么原因|写了什么|呢)?");
  private static final Pattern PAYMENT = Pattern.compile("(预付款|预付金|首款|首付款|首期款|尾款|末期款|付款|付钱)"
      + "(?:的)?(?:约定|条件|要求|期限|时间|条款|约定条款)?"
      + "(?:是|有|为|按)?(?:什么|哪些|怎么(?:约定|写|说|规定)(?:的)?|如何(?:约定|规定)|什么时候|哪天|何时)?");
  private static final Pattern NAMED_PAYMENT = Pattern.compile("(?:(?:当初|原来|原先)?(?:约定|约|登记|记载)(?:的)?)?"
      + "(?:(?:那|这)(?:一)?笔)?([\\p{L}\\p{N}]{1,25}款)[，,：:]?"
      + "(?:(?:验收|核验|交付|确认|签订|签署|签约)(?:完成|通过|合格|结束|完|后)(?:之后|以后|后)?)?"
      + "(?:还|可以|可|要|需|能|最晚|最多|再|在)*(?:隔|等|过)?(?:多久|多少天|几个工作日|几天|什么时候|何时)(?:内)?(?:才|再|应)?(?:付|支付|付款|结清)");

  record Request(RecordField field, String clauseName) {
    Request(RecordField field) { this(field,null); }
    boolean matches(Summary value) {
      // The contract provider labels a payment projection with the registered clause text.
      return clauseName == null || value.label().detail().contains(clauseName);
    }
  }

  static boolean mightMatch(String kind, String question) {
    return question != null && question.length() <= 280 && ("PROJECT".equals(kind) || "CONTRACT".equals(kind))
        && INDICATOR.matcher(question).find();
  }

  static Optional<Request> select(String question, Label record) {
    String kind = record.reference().kind();
    if (!mightMatch(kind,question)) return Optional.empty();
    String predicate = removeIdentifier(question,record.title());
    if (kind.equals("CONTRACT")) predicate = removeIdentifier(predicate,record.detail());
    predicate = predicate.replaceAll("[《》「」“”\"\\s]", "").replaceAll("[。！!？?，,：:；;]+$", "");
    predicate = normalizeLead(predicate,kind);
    if (kind.equals("CONTRACT")) {
      var named = NAMED_PAYMENT.matcher(predicate);
      if (named.matches()) return Optional.of(new Request(RecordField.PAYMENT,named.group(1)));
      var payment = PAYMENT.matcher(predicate);
      if (!payment.matches()) return Optional.empty();
      return Optional.of(new Request(switch (payment.group(1)) {
        case "预付款","预付金" -> RecordField.ADVANCE_PAYMENT;
        case "首款","首付款","首期款" -> RecordField.FIRST_PAYMENT;
        case "尾款","末期款" -> RecordField.FINAL_PAYMENT;
        default -> RecordField.PAYMENT;
      }));
    }
    if (PROGRESS.matcher(predicate).matches()) return Optional.of(new Request(RecordField.PROGRESS));
    if (BLOCK.matcher(predicate).matches()) return Optional.of(new Request(RecordField.BLOCKED_STEPS));
    if (NOTE.matcher(predicate).matches() && predicate.matches(".*(?:阻塞|卡住|受阻).*")) return Optional.of(new Request(RecordField.BLOCKED_NOTES));
    var parts = predicate.split("[，,；;？?]|(?:以及|还有|并说明|并给出)|和(?=(?:实际|记录|登记|原因|说明|备注))", -1);
    if (parts.length == 2 && BLOCK.matcher(parts[0]).matches()) {
      var note = normalizeLead(parts[1],kind);
      if (NOTE.matcher(note).matches() || note.matches("(?:原因|说明|备注)(?:是什么)?"))
        return Optional.of(new Request(RecordField.BLOCKED_NOTES));
    }
    return Optional.empty();
  }

  private static String normalizeLead(String value, String kind) {
    String type = kind.equals("PROJECT") ? "项目" : "合同";
    String text = LEAD.matcher(value).replaceFirst("").replaceFirst("^"+type,"");
    return LEAD.matcher(text).replaceFirst("").replaceFirst("^(?:[,，：:])","").replaceFirst("(?:呢|呀|啊)$","");
  }

  private static String removeIdentifier(String text, String literal) {
    return literal == null || literal.isBlank() || literal.equals("未填写") ? text
        : Pattern.compile(Pattern.quote(literal),Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher(text).replaceAll("");
  }
}
