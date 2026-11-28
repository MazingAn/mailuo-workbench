package mailuo.workbench.business.contracts.application;

import java.text.Normalizer;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import mailuo.workbench.business.contracts.api.ContractIntake.Clause;
import mailuo.workbench.business.contracts.api.ContractIntake.Schedule;

public final class ContractTimeline {
  private static final Pattern DATE = Pattern.compile("(?<!\\d)(\\d{4})[年./-](\\d{1,2})[月./-](\\d{1,2})(?!\\d)");
  private static final String COUNT = "[0-9零〇一二两三四五六七八九十百千陆]{1,8}";
  private static final String UNIT = "日历天|日历日|工作日|天|日|周|月|年";
  private static final String LIMIT = "(?:之?内|前|后)";
  private static final Pattern OFFSET = Pattern.compile(
      "(?:自|在)?(?:合同)?(签署|签订|签约|验收(?:合格|通过)?|终验|交付|交货|到货)(?:合同|生效)?"
          + "(?:之日起|之日后|之日|日起|之后|后|起|满|(?=" + COUNT + "(?:个)?(?:" + UNIT + ")" + LIMIT + "))"
          + "(" + COUNT + ")(?:个)?(" + UNIT + ")" + LIMIT + "?");

  private ContractTimeline() {}

  public static Schedule calculate(Schedule input) {
    var signedOn = date(input.signedOn());
    var milestones = input.milestones() == null ? List.<Clause>of() : input.milestones();
    var payments = input.payments() == null ? List.<Clause>of() : input.payments();
    var firstPass = milestones.stream().map(row -> plan(row, signedOn, List.of(), null)).toList();
    var agreedMilestones = firstPass.stream().map(row -> plan(row, signedOn, firstPass, row)).toList();
    var forecasted = agreedMilestones;
    // Relative clauses can refer to delivery, acceptance, and finally warranty or payment.
    for (int pass = 0; pass < 3; pass++) {
      var anchors = forecasted;
      forecasted = IntStream.range(0, anchors.size())
          .mapToObj(index -> forecast(agreedMilestones.get(index), signedOn, anchors, anchors.get(index))).toList();
      if (forecasted.equals(anchors)) break;
    }
    var anchors = forecasted;
    return new Schedule(input.signedOn(), forecasted,
        payments.stream().map(row -> forecast(plan(row, signedOn, agreedMilestones, null), signedOn, anchors, null)).toList());
  }

  private static Clause plan(Clause row, LocalDate signedOn, List<Clause> milestones, Clause self) {
    var target = due(row.due(), signedOn, milestones, self, false);
    boolean derived = row.due() != null && OFFSET.matcher(normalized(row.due())).find();
    var plannedOn = target != null ? target : derived ? null : date(row.plannedOn());
    return new Clause(row.text(), row.due(), row.source(), value(plannedOn), row.actualOn(), row.actualSource(),
        row.extensionMonths(), null);
  }

  private static Clause forecast(Clause row, LocalDate signedOn, List<Clause> milestones, Clause self) {
    var baseline = date(row.plannedOn());
    var fromAnchor = due(row.due(), signedOn, milestones, self, true);
    var expected = fromAnchor == null ? baseline : fromAnchor;
    if (expected != null && row.extensionMonths() != null) expected = expected.plusMonths(row.extensionMonths());
    String expectedOn = Objects.equals(expected, baseline) ? null : value(expected);
    return new Clause(row.text(), row.due(), row.source(), row.plannedOn(), row.actualOn(), row.actualSource(),
        row.extensionMonths(), expectedOn);
  }

  private static LocalDate due(String value, LocalDate signedOn, List<Clause> milestones, Clause self, boolean forecast) {
    if (value == null) return null;
    var text = normalized(value);
    var absolute = DATE.matcher(text);
    if (absolute.find()) {
      var target = fromParts(absolute.group(1), absolute.group(2), absolute.group(3));
      return absolute.find() ? null : target;
    }
    var rule = offset(text);
    if (rule == null) return null;
    String trigger = rule.trigger();
    var base = trigger.startsWith("签") ? signedOn : anchor(trigger, milestones, self, forecast);
    if (base == null) return null;
    return switch (rule.unit()) {
      case "周" -> base.plusWeeks(rule.length());
      case "月" -> base.plusMonths(rule.length());
      case "年" -> base.plusYears(rule.length());
      default -> base.plusDays(rule.length());
    };
  }

  private record Offset(String trigger, int length, String unit) {}

  private static Offset offset(String text) {
    var match = OFFSET.matcher(text);
    if (!match.find()) return null;
    var rule = new Offset(match.group(1), count(match.group(2)), match.group(3));
    return match.find() || rule.length() < 0 || rule.unit().equals("工作日") ? null : rule;
  }

  private static Offset relativeNodeRule(Clause target) {
    if (target.due() == null) return null;
    var text = normalized(target.due());
    if (DATE.matcher(text).find()) return null;
    var rule = offset(text);
    return rule == null || rule.trigger().startsWith("签") ? null : rule;
  }

  static Clause uniquePrerequisite(Clause target, List<Clause> milestones, Clause self) {
    var rule = relativeNodeRule(target);
    if (rule == null) return null;
    var matching = matchingAnchors(rule.trigger(), milestones, self);
    return matching.size() == 1 ? matching.getFirst() : null;
  }

  static Clause actualAcceptanceBasis(Clause target, List<Clause> milestones, Clause self) {
    var rule = relativeNodeRule(target);
    if (rule == null || !isAcceptance(rule.trigger())) return null;
    return actualAnchor(rule.trigger(), matchingAnchors(rule.trigger(), milestones, self), self);
  }

  private static boolean isAcceptance(String trigger) {
    return trigger.startsWith("验收") || trigger.equals("终验");
  }

  private static boolean warranty(Clause self) {
    return self != null && normalized(self.text()).matches(".*(?:质保|保修).*");
  }

  private static List<Clause> matchingAnchors(String trigger, List<Clause> milestones, Clause self) {
    var label = Pattern.compile(trigger.equals("终验") ? "终验|最终验收|竣工验收"
        : isAcceptance(trigger) ? "验收|终验" : "交付|交货|到货");
    return milestones.stream().filter(row -> row != self && label.matcher(normalized(row.text())).find())
        .filter(row -> row.due() == null || !label.matcher(normalized(row.due())).find()).toList();
  }

  private static Clause actualAnchor(String trigger, List<Clause> matching, Clause self) {
    if (isAcceptance(trigger) && warranty(self)) {
      var actual = matching.stream().filter(row -> date(row.actualOn()) != null).toList();
      if (actual.stream().map(Clause::actualOn).distinct().count() == 1) return actual.getFirst();
      return null;
    }
    return matching.size() == 1 && date(matching.getFirst().actualOn()) != null ? matching.getFirst() : null;
  }

  private static LocalDate anchor(String trigger, List<Clause> milestones, Clause self, boolean forecast) {
    var matching = matchingAnchors(trigger, milestones, self);
    var actual = actualAnchor(trigger, matching, self);
    if (actual != null) return date(actual.actualOn());
    if (isAcceptance(trigger) && warranty(self)) {
      return forecast && matching.size() == 1 ? date(matching.getFirst().expectedOn()) : null;
    }
    if (matching.size() != 1) return null;
    var row = matching.getFirst();
    return date(forecast && row.expectedOn() != null ? row.expectedOn() : row.plannedOn());
  }

  public static String relativeTerm(String text) {
    var match = OFFSET.matcher(normalized(text));
    if (!match.find()) return null;
    String term = match.group();
    return match.find() ? null : term;
  }

  private static int count(String text) {
    if (text.matches("[0-9]{1,4}")) return Integer.parseInt(text);
    if (text.matches("[0-9]+")) return -1;
    int sum = 0, digit = 0;
    for (char value : text.replace('两', '二').replace('〇', '零').replace('陆', '六').toCharArray()) {
      int place = switch (value) { case '十' -> 10; case '百' -> 100; case '千' -> 1000; default -> 0; };
      if (place != 0) {
        sum += (digit == 0 ? 1 : digit) * place;
        digit = 0;
      } else {
        digit = "零一二三四五六七八九".indexOf(value);
        if (digit < 0) return -1;
      }
    }
    return sum + digit;
  }

  private static String value(LocalDate date) { return date == null ? null : date.toString(); }

  static String dateIn(String value) {
    if (value == null) return null;
    var match = DATE.matcher(normalized(value));
    if (!match.find()) return null;
    var found = fromParts(match.group(1), match.group(2), match.group(3));
    return found == null || match.find() ? null : found.toString();
  }

  public static String normalized(String value) {
    return Normalizer.normalize(value, Normalizer.Form.NFKC).replaceAll("\\s+", "");
  }

  private static LocalDate date(String text) {
    if (text == null) return null;
    try { return LocalDate.parse(text); } catch (DateTimeParseException invalid) { return null; }
  }

  private static LocalDate fromParts(String year, String month, String day) {
    try { return LocalDate.of(Integer.parseInt(year), Integer.parseInt(month), Integer.parseInt(day)); }
    catch (java.time.DateTimeException invalid) { return null; }
  }
}

