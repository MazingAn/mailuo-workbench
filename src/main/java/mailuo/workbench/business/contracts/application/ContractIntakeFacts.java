package mailuo.workbench.business.contracts.application;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import mailuo.workbench.business.contracts.api.ContractIntake.AgentSource;
import mailuo.workbench.business.contracts.api.ContractIntake.Clause;
import mailuo.workbench.business.contracts.api.ContractIntake.Content;
import mailuo.workbench.business.contracts.api.ContractIntake.FieldEvidence;
import mailuo.workbench.business.contracts.api.ContractIntake.Preview;
import mailuo.workbench.business.contracts.api.ContractIntake.Schedule;
import mailuo.workbench.business.contracts.api.ContractIntake.TextBatch;

/** Turns signed-document wording into the small set of obligations shown on the intake card. */
final class ContractIntakeFacts {
  private static final Pattern LINE = Pattern.compile("^\\[([^]]+)]\\h*(.+)$");
  private static final Pattern RATE = Pattern.compile("(\\d{1,3}(?:\\.\\d{1,2})?)\\s*[%％]");
  private static final Pattern EXCEPTION = Pattern.compile("违约|赔偿|罚款|退还|解除合同|重新计算|延期支付|故障次数|争议");
  private static final Pattern PAYMENT = Pattern.compile("支付|付款|付清|结清|预付款|质保金|质量保证金");
  private static final Pattern ACCEPTANCE_ACTION = Pattern.compile("(?:组织|完成|通过|进行|安排|开展|实施).{0,12}(?:验收|终验)|(?:最终|竣工|终验)");
  private static final Pattern DELIVER = Pattern.compile("完成.{0,22}(?:交付|交货|交装)|(?:交付|交货)(?:期限|时间|日期)|(?:交付|交货)至");

  record SourceLine(String source, String text) {}
  private record Pick(String name, String due, SourceLine line, int score) {
    Clause clause() { return new Clause(name, due, line.source()); }
  }

  private ContractIntakeFacts() {}

  static Preview compact(AgentSource source) {
    var baseline = source.preview();
    var raw = baseline.content();
    var lines = sourceLines(source.batches());
    var evidence = new ArrayList<>(baseline.evidence());
    var work = ContractWorkScope.summarize(lines, evidence);
    var milestones = new LinkedHashMap<String, Pick>();
    var payments = new LinkedHashMap<String, Pick>();
    for (var line : lines) {
      if (ContractWorkScope.attachmentHeading(line.text())) break;
      for (String sentence : line.text().split("[。；;]")) {
        if (sentence.isBlank()) continue;
        collect(new SourceLine(line.source(), sentence.strip()), milestones, payments);
      }
    }
    var candidate = baseline.candidate();
    var schedule = ContractTimeline.calculate(new Schedule(candidate == null ? null : candidate.signedOn(),
        clauses(milestones, evidence), clauses(payments, evidence)));
    var sorted = schedule.milestones().stream().sorted(
        Comparator.comparing(Clause::plannedOn, Comparator.nullsLast(Comparator.naturalOrder()))).toList();
    var delivery = milestones.get("交付");
    if (delivery != null) evidence.add(new FieldEvidence("deliveryCycle", delivery.line().source(), delivery.line().text()));
    var content = new Content(work.summary(), work.article() == null ? raw.technicalExcerpt() : work.article(),
        work.articleSource() == null ? raw.technicalSource() : work.articleSource(), sorted,
        raw.amount(), raw.currency(), raw.amountSource(), schedule.payments(),
        delivery == null ? raw.deliveryCycle() : delivery.line().text());
    return new Preview(content, baseline.notices(), candidate, null, evidence, baseline.partyNames());
  }

  static List<SourceLine> sourceLines(List<TextBatch> batches) {
    var lines = new ArrayList<SourceLine>();
    for (var batch : batches) for (String entry : batch.text().lines().toList()) {
      var match = LINE.matcher(entry);
      if (match.matches()) lines.add(new SourceLine(match.group(1), match.group(2).strip()));
    }
    return lines;
  }

  private static void collect(SourceLine line, Map<String, Pick> milestones, Map<String, Pick> payments) {
    String text = line.text();
    if (EXCEPTION.matcher(text).find()) return;
    String due = ContractTimeline.relativeTerm(text);
    if (due == null) due = ContractTimeline.dateIn(text);
    if (PAYMENT.matcher(text).find()) {
      collectPayment(line, due, payments);
      return;
    }
    if (due == null && !ACCEPTANCE_ACTION.matcher(text).find()) return;
    if (text.contains("评审") && (text.contains("方案") || text.contains("技术")) && due != null)
      pick(milestones, "技术方案评审", "技术方案评审", due, line, 2);
    else if (DELIVER.matcher(text).find() && due != null)
      pick(milestones, "交付", text.contains("系统") ? "系统交付" : "交付", due, line, text.contains("整体") ? 3 : 2);
    else if (text.matches(".*(?:质保期|保修期)(?:为|自|从|[:：]).*") && due != null)
      pick(milestones, "质保", "质保到期", due, line, 2);
    else if (ACCEPTANCE_ACTION.matcher(text).find())
      pick(milestones, "验收", "验收", due, line, due == null ? 0 : 2);
    else if (text.matches(".*(?:服务期|工期|有效期|履约期限|合同期限)(?:为|自|从|[:：]).*") && due != null)
      pick(milestones, "约定期限", "约定期限", due, line, 2);
  }

  private static void collectPayment(SourceLine line, String due, Map<String, Pick> payments) {
    String text = line.text();
    var rate = RATE.matcher(text);
    String share = rate.find() ? rate.group(1) + "%" : "";
    String stage;
    if (text.matches(".*(?:质量保证金|质保金).*")) stage = "质保金";
    else if (text.matches(".*(?:预付款|首付款|首款|定金).*")) stage = "预付款";
    else if (text.matches(".*(?:尾款|余款).*")) stage = "尾款";
    else if (text.contains("验收")) stage = "验收款";
    else if (text.matches(".*(?:交货|交付|到货).*")) stage = "交付款";
    else if (text.contains("进度款")) stage = "进度款";
    else if (due != null) stage = "合同付款";
    else return;
    if (due == null && share.isEmpty()) return;
    String name = share.isEmpty() ? stage : stage + " · " + share;
    pick(payments, stage, name, due, line, (due == null ? 0 : 2) + (share.isEmpty() ? 0 : 1));
  }

  private static void pick(Map<String, Pick> rows, String key, String name, String due, SourceLine line, int score) {
    var old = rows.get(key);
    if (old == null || old.score() < score) rows.put(key, new Pick(name, due, line, score));
  }

  private static List<Clause> clauses(Map<String, Pick> rows, List<FieldEvidence> evidence) {
    return rows.values().stream().map(row -> {
      evidence.add(new FieldEvidence(row.name(), row.line().source(), row.line().text()));
      return row.clause();
    }).toList();
  }
}
