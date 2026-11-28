package mailuo.workbench.ai.conversation.application;

import java.util.*;
import java.util.regex.Pattern;
import mailuo.workbench.ai.conversation.api.ResourceContext.Label;
import mailuo.workbench.ai.conversation.api.ResourceContext.Ref;

/** Resolves competing visible labels using identifiers actually supplied in this turn. */
final class TurnObjectBinding {
  private TurnObjectBinding() {}
  private static final Pattern POINTER = Pattern.compile(
      "^\\s*(?:(?:请问|请告诉我|那么?|所以|接着|嗯)[，,\\s]*)?(?:它|(?:这|那)(?:个|一|道|家|份|项|段)|"
      + "接下来|下一步|然后呢|还差|(?:刚才|刚刚|上次|上一轮|上面)(?:说|那|的)|(?:眼下|目前|现在).{0,6}(?:这|那)(?:个|道|项|段))");
  private static final Pattern EXPLICIT_CHANGE = Pattern.compile("改查|换查|换成|换到|换一个|另一个|另外一[个项家份]|(?:我要问|我问的|我说的|我指的|名字)是|名叫|名为|[《「“\"]");

  // A demonstrative can introduce an unknown proper name ("那个北河项目") as well as refer back to a record.
  private static final Pattern NEW_NOUN = Pattern.compile("(?:[这那](?:一?[个份项家]))(?!项目|合同|客户)[\\p{L}0-9_-]{2,28}(?:项目|合同|客户)(?:的|目前|最近|现在|情况|[，,？?。]|$)|对比|相比|比较|比起");

  static boolean refersToCurrent(String question) {
    return POINTER.matcher(question).find() && !namesNewTarget(question);
  }

  static boolean namesNewTarget(String question) {
    return EXPLICIT_CHANGE.matcher(question).find() || NEW_NOUN.matcher(question).find();
  }

  static List<Label> named(String question, List<Label> labels, List<Ref> selected) {
    var byTitle = new LinkedHashMap<String,List<Label>>();
    for (var label : labels) byTitle.computeIfAbsent(label.title().toLowerCase(Locale.ROOT), ignored -> new ArrayList<>()).add(label);
    var result = new ArrayList<Label>();
    for (var sameName : byTitle.values()) {
      var numbered = sameName.stream().filter(label -> !"PROJECT".equals(label.reference().kind()) && suppliedNumber(question,label.detail())).toList();
      if (!numbered.isEmpty()) { result.addAll(numbered); continue; }
      var typed = sameName.stream().filter(label -> explicitlyTyped(question,label)).toList();
      var relevant = typed.isEmpty() ? sameName : typed;
      var pinned = relevant.stream().filter(label -> selected.contains(label.reference())).toList();
      result.addAll(pinned.isEmpty() ? relevant : pinned);
    }
    return List.copyOf(result);
  }

  private static boolean suppliedNumber(String question, String number) {
    return number != null && !number.isBlank() && !number.equals("未填写")
        && Pattern.compile("(?<![A-Za-z0-9_/-])" + Pattern.quote(number) + "(?![A-Za-z0-9_/-])", Pattern.CASE_INSENSITIVE|Pattern.UNICODE_CASE)
            .matcher(question).find();
  }

  private static boolean explicitlyTyped(String question, Label label) {
    String kind = switch (label.reference().kind()) {case "PROJECT" -> "项目"; case "CUSTOMER" -> "客户"; case "CONTRACT" -> "合同"; default -> "";};
    String title = Pattern.quote(label.title());
    return !kind.isEmpty() && Pattern.compile(kind+"[：:《「“\\s]*"+title+"|"+title+"[》」”\\s]*(?:(?:这|那)[个家份项])?"+kind,
        Pattern.CASE_INSENSITIVE|Pattern.UNICODE_CASE).matcher(question).find();
  }
}
