package mailuo.workbench.ai.conversation.application;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Split independent requests only when each has its own object and requested result. */
final class TurnClauses {
  private TurnClauses() {}
  private static final String CONJUNCTION = "(?:另外|顺便|以及|同时|还要|并且|再帮我查|再告诉我)";
  private static final Pattern JOIN = Pattern.compile("[，,；;？?。]+\\s*" + CONJUNCTION + "?|" + CONJUNCTION);
  private static final Pattern EXPLICIT_JOIN = Pattern.compile(CONJUNCTION);
  private static final Pattern OBJECT = Pattern.compile("公司|单位|全司|同事|员工|合同|项目|客户|[\\p{IsHan}]{1,20}(?:部|组|中心|办公室|科|处)");
  private static final Pattern RESULT = Pattern.compile("多少|有几|几[位名个套]|是谁|有谁|有哪些|哪[个位些]|谁|人数|名单|姓名|负责人|日期|期限|金额|总价|进度|状态|摘要");
  private static final Pattern DEPENDENT = Pattern.compile("如果|假如|假设|一旦|之前|前提|翻译|改写|润色|复述|转述|举例|不要查|别查|排除|改为|改成|任命|设置为|删除|修改|保存|办理");
  // Literal fragments must cover the whole utterance. Only separators and request conjunctions may be omitted.
  private static final Pattern CONNECTOR = Pattern.compile("(?:[\\s，,。；;？?！!、：:]|而且|另外|以及|同时|还有|顺便|和|并且|并|再|也|然后|再帮我查|再告诉我)*");
  // This is a routing boundary only. The model receives the intact utterance and chooses its scopes.
  static boolean spansBusinessRecords(String text) {
    boolean project = text.contains("项目") || text.contains("工程");
    boolean agreement = text.contains("合同") || text.contains("协议") || text.contains("订单");
    return project && agreement && JOIN.split(text.strip()).length > 1;
  }

  // On model failure only complete self-contained, provable reads. Preserve every other segment as unresolved.
  static List<String> separateRequests(String text) {
    if (text.length()>2400 || text.matches("(?s).*(?:[《「“\\\"]|如果|假如|假设|前提|一旦|否则).*")) return List.of();
    var parts = java.util.Arrays.stream(text.split("[；;。！？!?\\n]+"))
        .map(String::strip).filter(s -> !s.isEmpty()).toList();

    return parts.size()>=2 && parts.size()<=TurnIntent.MAX_STEPS ? parts : List.of();
  }

  // This small positive grammar is used only while the interpreter is unavailable. It recognizes
  // an explicit request with its own noun phrase. A bare qualification cannot license a sibling read.
  private static final Pattern ABSOLUTE_REQUEST = Pattern.compile(
      "^(?:请)?(?:查询|核对|统计|查阅|检索|列出|计算)(?:一下)?([\\p{L}0-9·_-]{2,60})$");
  static boolean selfContainedRequest(String clause) {
    var match=ABSOLUTE_REQUEST.matcher(clause.strip());
    if (!match.matches()) return false;
    String object=match.group(1);
    return !object.endsWith("的") && !TurnObjectBinding.refersToCurrent(object)
        && !object.matches("^(?:其中|这些|那些|它|其余|剩下|以上|上述|前述|刚才|只|仅|除).*");
  }

  static boolean covers(String original, List<TurnIntent.Step> steps) {
    int pos = 0;
    for (var step : steps) {
      int start = original.indexOf(step.clause(), pos);
      if (start < pos || !CONNECTOR.matcher(original.substring(pos, start)).matches()) return false;
      pos = start + step.clause().length();
    }
    return CONNECTOR.matcher(original.substring(pos)).matches();
  }

  static boolean covers(String original, String clause) {
    if (clause.isBlank()) return false;
    int start=original.indexOf(clause);
    return start>=0 && CONNECTOR.matcher(original.substring(0,start)).matches()
        && CONNECTOR.matcher(original.substring(start+clause.length())).matches();
  }

  static List<String> independent(String original) {
    if (original.length() > 1200 || original.matches("(?s).*[《「“\\\"].*") || DEPENDENT.matcher(original).find()) return List.of();
    var pieces = new ArrayList<String>();
    int start = 0;
    var join = JOIN.matcher(original);
    while (join.find()) {
      var current = original.substring(start, join.start()).strip();
      String next = original.substring(join.end());
      // Two clauses mentioning the same kind of record can be a selection followed by its fields.
      // Let the interpreter see both. It can still return separate steps for two independently named records.
      String following = JOIN.split(next, 2)[0];
      if (List.of("合同", "项目", "客户").stream().anyMatch(kind -> current.contains(kind) && following.contains(kind))) continue;
      // A named item need not contain a word such as “项目”. An explicit conjunction can introduce it.
      boolean linked = EXPLICIT_JOIN.matcher(join.group()).find() && RESULT.matcher(current).find() && RESULT.matcher(next).find()
          && (OBJECT.matcher(current).find() || OBJECT.matcher(next).find());
      if (linked || isRequest(current) && isRequest(next)) {
        pieces.add(current);
        start = join.end();
      }
    }
    if (pieces.isEmpty()) return List.of();
    pieces.add(original.substring(start).strip());
    return List.copyOf(pieces);
  }
  private static boolean isRequest(String clause) {
    return OBJECT.matcher(clause).find() && RESULT.matcher(clause).find();
  }
}
