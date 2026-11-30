package mailuo.workbench.business.meetings.domain;

import java.util.*;
import java.util.regex.Pattern;
import mailuo.workbench.business.meetings.api.MeetingFile.*;

/** 只为有原话依据的具名分工或第一人称承诺预选责任人，其他情形交由签发人核对。 */
public final class MeetingActionOwner {
  private static final Pattern UNCERTAIN = Pattern.compile("如果|假如|可能|建议|希望|是否|能否|不[是会能]|不由|不用|无需|没说|尚未|我来不|吗|[？?]|[“”「」\"‘’]|转述|曾说|说过|(?:说|表示|提到)[，,:：]");
  private static final Pattern SELF = Pattern.compile("(?:^|[，,：:\\s])我(?:来|会|将|负责|承诺|保证|承担|牵头|跟进|整理|提交|准备|明天|今天|本周|下周)");
  private static final String ROLE = "(?:来|负责|承担|牵头|跟进|承办)";
  private MeetingActionOwner() {}

  public static String resolve(List<Person> people, Segment segment, String quote, String boundId, String proposed) {
    String sentence = null;
    for (var part : segment.text().split("(?<=[。！？!?；;])")) {
      if (!part.contains(quote)) continue;
      if (sentence != null || UNCERTAIN.matcher(part).find()) return null;
      sentence = part;
    }
    if (sentence == null) return null;
    var mentioned = people.stream().filter(p -> !p.name().isBlank() && quote.contains(p.name())).toList();
    if (!mentioned.isEmpty()) {
      if (mentioned.size() != 1 || SELF.matcher(quote).find()) return null;
      var named = mentioned.getFirst();
      var name = Pattern.quote(named.name());
      var role = Pattern.compile(name + "\\s*" + ROLE + "|(?:交给|指派给|分派给|由)\\s*" + name);
      if (role.matcher(quote).find()) return named.id();
      // 例如“王华明天提交工时表”。只有模型和原话均明确指向同一人时才采用。
      var namedWork = Pattern.compile("^" + name + "(?:今天|明天|后天|本周[一二三四五六日]?|下周[一二三四五六日]?)?(?:提交|整理|准备|收集|发送|复核|核对|汇总|交付)");
      if (namedWork.matcher(quote.stripLeading()).find() && named.id().equals(proposed))
        return named.id();
      return null;
    }
    if (!SELF.matcher(quote).find() || !SELF.matcher(sentence).find()) return null;
    if (segment.speakerGroupId() != null) return boundId;
    var manual = people.stream().filter(p -> p.name().equals(segment.speaker())).toList();
    return manual.size() == 1 ? manual.getFirst().id() : null;
  }
}
