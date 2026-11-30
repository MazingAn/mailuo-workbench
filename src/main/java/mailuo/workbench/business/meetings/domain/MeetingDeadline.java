package mailuo.workbench.business.meetings.domain;

import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.regex.Pattern;

/** 模型负责把期限与任务对应，日历换算只接受能在原话中核实的单个日期。 */
public final class MeetingDeadline {
  private static final Pattern WEEK = Pattern.compile("(本|这|下)(?:个)?(?:周|星期|礼拜)([一二三四五六日天])");
  private static final Pattern DATE = Pattern.compile("([0-9]{4})年([0-9]{1,2})月([0-9]{1,2})(?:日|号)");
  private static final Pattern UNCERTAIN = Pattern.compile("暂定|争取|可能|大概|尽量|或|待定|待确认|再定|再说|另行|未定|不确定|不一定|尚未|没定|不是|取消|如果|能否|[？?]");

  private MeetingDeadline() {}

  public static LocalDate resolve(String phrase, String quote, String segment, LocalDate meetingDay) {
    if (phrase == null || phrase.isBlank() || !quote.contains(phrase)) return null;
    // Read the whole sentence so a shortened quotation cannot erase “暂定” or an alternative date.
    var relevant = segment.split("(?<=[。！？!?；;])");
    String sentence = null;
    for (var part : relevant) {
      if (!part.contains(phrase)) continue;
      if (sentence != null || UNCERTAIN.matcher(part).find()) return null;
      sentence = part;
    }
    if (sentence == null) return null;
    try {
      var week = WEEK.matcher(phrase);
      if (week.matches()) {
        var monday = meetingDay.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        int day = "一二三四五六日".indexOf(week.group(2).replace('天','日'));
        return monday.plusWeeks(week.group(1).equals("下") ? 1 : 0).plusDays(day);
      }
      var full = DATE.matcher(phrase);
      if (full.matches()) return LocalDate.of(Integer.parseInt(full.group(1)), Integer.parseInt(full.group(2)), Integer.parseInt(full.group(3)));
      return switch (phrase) {
        case "今天" -> meetingDay;
        case "明天" -> meetingDay.plusDays(1);
        case "后天" -> meetingDay.plusDays(2);
        default -> phrase.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}") ? LocalDate.parse(phrase) : null;
      };
    } catch (DateTimeException invalidDate) { return null; }
  }
}
