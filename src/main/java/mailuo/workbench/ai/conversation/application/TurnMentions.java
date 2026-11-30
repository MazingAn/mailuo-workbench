package mailuo.workbench.ai.conversation.application;

import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Locale;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import mailuo.workbench.ai.conversation.api.ResourceContext.Label;
import mailuo.workbench.ai.conversation.api.ResourceContext.Ref;
import mailuo.workbench.platform.identity.api.Actor;

/** Local noun-phrase hints. Only an exact, currently visible business label can establish a mention. */
public final class TurnMentions {
  private static final Set<String> KINDS = Set.of("PROJECT", "CUSTOMER", "CONTRACT");
  private static final int MAX_TERMS = 512, MAX_RESULTS = 8;
  private static final Pattern QUOTED = Pattern.compile("“([^”]{2,120})”|「([^」]{2,120})」|《([^》]{2,120})》|\"([^\"]{2,120})\"");
  private static final Pattern NUMBER = Pattern.compile("(?<![A-Za-z0-9_/-])(?:[A-Za-z0-9]+(?:[-_/][A-Za-z0-9]+)+|[A-Za-z]{1,12}[0-9]{3,})(?![A-Za-z0-9_/-])");
  private static final Pattern ENTITY = Pattern.compile("[\\p{L}\\p{N}][\\p{L}\\p{N} .·&()（）_/-]{1,119}");
  private static final Pattern HAN = Pattern.compile("\\p{IsHan}{2,}");
  private static final Pattern SMALL_TALK = Pattern.compile(
      "\\s*(?:(?:你好|您好|早上好|下午好|晚上好|谢谢|辛苦了|再见)[呀啊啦]*[，,。.!！?？\\s]*)?"
      + "(?:(?:请|请你|帮我|给我|麻烦你)?(?:讲|说|写|编)(?:一?[个段首])?(?:笑话|故事|诗)(?:吧|吗|呀|啊)?)?[。.!！?？\\s]*");
  private static final Set<String> GENERIC = Set.of("公司","企业","客户","合同","项目","部门","员工","资料","档案","编号","进度","状态","名称","今天","昨天","明天","目前","现在");
  private final ResourceContexts resources;

  public TurnMentions(ResourceContexts resources) { this.resources = resources; }

  record Discovery(List<Label> named,List<Label> selected,boolean overflow) {
    List<Label> targets() { return named.isEmpty() ? selected : named; }
    Discovery complete() {
      if (overflow) throw ambiguous();
      return this;
    }
  }

  public List<Label> find(Actor actor, String question, List<Ref> selected) {
    return discover(actor,question,selected).targets();
  }

  Discovery discover(Actor actor,String question,List<Ref> selected) {
    return hints(actor,question,selected,null).complete();
  }

  Discovery hints(Actor actor,String question,List<Ref> selected,String kind) {
    var explicit = selected == null ? List.<Ref>of() : selected.stream()
        .filter(ref -> ResourceContexts.validId(ref) && KINDS.contains(ref.kind())).distinct().toList();
    if (explicit.size() > MAX_RESULTS) throw ambiguous();
    var selectedLabels = explicit.isEmpty() ? List.<Label>of() : resources.labels(actor, explicit);
    if (selectedLabels.size() != explicit.size()) throw new TurnIntent.Clarify("所引用的部分档案当前无法读取，请重新选择。");
    var terms = question == null || question.isBlank() || question.length() > 1200 || SMALL_TALK.matcher(question).matches()
        ? Set.<String>of() : candidates(question);
    if (terms.isEmpty()) return new Discovery(List.of(),selectedLabels,false);
    var matches = resources.exact(actor, List.copyOf(terms), kind, 32);
    if (matches.hasMore()) return new Discovery(List.of(),selectedLabels,true);
    var refs = matches.items().stream().filter(label -> matched(label, terms)).map(Label::reference).toList();
    var current = resources.labels(actor, refs).stream().filter(label -> matched(label, terms)).toList();
    var occurrences = new ArrayList<Mention>();
    String spoken = question.toLowerCase(Locale.ROOT);
    for (var label : current) for (var term : terms) if (identifies(label, term)) {
      String key = term.toLowerCase(Locale.ROOT);
      for (int index = spoken.indexOf(key); index >= 0; index = spoken.indexOf(key, index + 1))
        occurrences.add(new Mention(label.reference(), index, index + key.length()));
    }
    var independent = new HashSet<Ref>();
    occurrences.sort(Comparator.comparingInt(Mention::start).thenComparing(Comparator.comparingInt(Mention::end).reversed()));
    int lastStart = -1, maxEnd = -1;
    for (var mention : occurrences) {
      if (mention.end() > maxEnd) {
        lastStart = mention.start();
        maxEnd = mention.end();
      }
      if (mention.start() == lastStart && mention.end() == maxEnd) independent.add(mention.ref());
    }
    var literal = current.stream().filter(l -> independent.contains(l.reference())).toList();
    var named = TurnObjectBinding.named(question,literal,explicit);
    return named.size() > MAX_RESULTS ? new Discovery(List.of(),selectedLabels,true) : new Discovery(named,selectedLabels,false);
  }

  private record Mention(Ref ref, int start, int end) {}

  private static boolean matched(Label label, Set<String> terms) {
    return terms.stream().anyMatch(term -> identifies(label,term));
  }
  private static boolean identifies(Label label, String term) {
    return term.equalsIgnoreCase(label.title()) || !label.reference().kind().equals("PROJECT")
        && !term.equals("未填写") && term.equalsIgnoreCase(label.detail());
  }

  private static void add(Set<String> terms, String raw) {
    String term = raw.strip();
    if (ENTITY.matcher(term).matches()) terms.add(term);
    if (terms.size() > MAX_TERMS) throw ambiguous();
  }

  private static Set<String> candidates(String question) {
    var explicit = new LinkedHashSet<String>();
    var quoted = QUOTED.matcher(question);
    while (quoted.find())
      for (int i = 1; i <= quoted.groupCount(); i++)
        if (quoted.group(i) != null) add(explicit, quoted.group(i));
    var numbers = NUMBER.matcher(question);
    while (numbers.find()) add(explicit, numbers.group());
    var all = new LinkedHashSet<>(explicit);
    var runs = HAN.matcher(question);
    while (runs.find()) {
      int[] chars = runs.group().codePoints().toArray();
      // For longer prose defer entity extraction to the structured interpreter. Never use a truncated page of phrases.
      if (chars.length > 64) return explicit;
      for (int width = chars.length; width >= 2; width--)
        for (int start = chars.length - width; start >= 0; start--) {
          var term = new String(chars, start, width);
          if (!GENERIC.contains(term)) all.add(term);
          if (all.size() > MAX_TERMS) return explicit;
        }
    }
    return all;
  }
  private static TurnIntent.Clarify ambiguous() {
    return new TurnIntent.Clarify("涉及的档案较多，请在输入框引用本次要查询的具体档案。");
  }
}
