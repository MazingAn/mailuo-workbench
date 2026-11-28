package mailuo.workbench.ai.conversation.application;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/** Poses a choice of object types without consulting or naming any business records. */
final class CapabilityClarification {
  private CapabilityClarification() {}

  private enum Kind {
    CONTRACT("合同", "哪份", "合同"),
    CUSTOMER("客户", "哪位或哪家", "客户(?!经理)"),
    PROJECT("项目", "哪个", "项目(?!组|经理)"),
    DEPARTMENT("部门", "哪个", "部门(?!经理)"),
    EMPLOYEE("员工", "哪位", "员工|同事"),
    INVOICE("发票", "哪张", "发票"),
    TASK("待办", "哪项", "待办|工作任务"),
    DOCUMENT("知识资料", "哪份", "知识资料|知识文档|项目资料|文档"),
    APPROVAL("审批事项", "哪项", "审批事项|审批单"),
    SOP("流程", "哪个", "流程|SOP");

    final String label;
    final String which;
    final Pattern literal;
    Kind(String label, String which, String literal) {
      this.label = label;
      this.which = which;
      this.literal = Pattern.compile(literal, Pattern.CASE_INSENSITIVE);
    }

    static Optional<Kind> key(String key) {
      for (var kind : values()) {
        if (kind.name().equalsIgnoreCase(key) || kind.label.equals(key)) return Optional.of(kind);
      }
      return Optional.ofNullable(switch (key) {
        case "市场客户" -> CUSTOMER;
        case "知识库" -> DOCUMENT;
        case "审批" -> APPROVAL;
        case "岗位流程" -> SOP;
        default -> null;
      });
    }
  }

  private record Hit(Kind kind, int start, int end) {}
  private static final Pattern EXCLUDED = Pattern.compile("(?:排除|除去|不含|别查|不查|不是|并非|不用查|不要(?:查|看|选)?)\\s*$");
  private static final Pattern CHOICE = Pattern.compile("[^。！？；;!?\\n]{0,12}(?:还是|或者|抑或|或|[/／、])[^。！？；;!?\\n]{0,12}");

  static Optional<String> objectQuestion(TurnIntent.Diagnostic hint, String question, BusinessCapabilities.Candidates catalog) {
    if (hint == null || hint.reason() != TurnIntent.Gap.OBJECT || question == null) return Optional.empty();

    var hits = new ArrayList<Hit>();
    for (var kind : Kind.values()) {
      var word = kind.literal.matcher(question);
      while (word.find()) hits.add(new Hit(kind, word.start(), word.end()));
    }
    hits.sort(Comparator.comparingInt(Hit::start).thenComparing(Comparator.comparingInt(Hit::end).reversed()));
    var mentioned = new LinkedHashSet<Kind>();
    var alternatives = new LinkedHashSet<Kind>();
    var excluded = EnumSet.noneOf(Kind.class);
    Hit previous = null;
    int end = 0;
    for (var hit : hits) {
      if (hit.start() < end) continue;
      end = hit.end();
      if (EXCLUDED.matcher(question.substring(0, hit.start())).find()) {
        excluded.add(hit.kind());
        previous = null;
        continue;
      }
      mentioned.add(hit.kind());
      if (previous != null && CHOICE.matcher(question.substring(previous.end(), hit.start())).matches()) {
        alternatives.add(previous.kind());
        alternatives.add(hit.kind());
      }
      previous = hit;
    }
    var kinds = alternatives.size() >= 2 ? alternatives : mentioned;
    if (kinds.size() < 2 && catalog != null) {
      var inferred = new LinkedHashSet<Kind>();
      for (var id : hint.candidateIds()) {
        catalog.find(id).filter(d -> d.mode() != BusinessCapabilities.Mode.CONTROL)
            .ifPresent(d -> addCandidateKinds(d, inferred));
      }
      inferred.removeAll(excluded);
      kinds.addAll(inferred);
    }
    if (kinds.isEmpty()) return Optional.empty();
    if (kinds.size() == 1) {
      var kind = kinds.getFirst();
      return Optional.of("你指的是" + kind.which + kind.label + "？可以告诉我名称或编号。");
    }
    var names = kinds.stream().map(k -> k.label).toList();
    return Optional.of("你指的是" + String.join("、", names.subList(0, names.size() - 1)) + "还是" + names.getLast() + "？");
  }

  private static void addCandidateKinds(BusinessCapabilities.Definition definition, Set<Kind> kinds) {
    // An operation about contracts can accept a customer as a filter. Prefer the operation's own object.
    var primary = Kind.key(definition.id().split("\\.", 2)[0]).or(() -> Kind.key(definition.domain()));
    if (primary.isPresent()) kinds.add(primary.get());
    else for (var ref : definition.referenceKinds()) Kind.key(ref).ifPresent(kinds::add);
  }
}
