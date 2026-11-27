package mailuo.workbench.business.contracts.application;

import java.math.BigDecimal;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import mailuo.workbench.business.contracts.api.ContractIntake.*;
import mailuo.workbench.business.contracts.api.ContractFollowUp;
import mailuo.workbench.business.contracts.api.ContractFile;
import mailuo.workbench.business.contracts.api.ContractLifecycle.Status;
import mailuo.workbench.business.contracts.port.out.ContractModel;
import mailuo.workbench.business.contracts.port.out.ContractAgentSessions;
import mailuo.workbench.platform.identity.api.Actor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

public final class ContractIntakeAgent {
  private static final Pattern MARKER = Pattern.compile("^\\[([^\\]]+)]\\s*(.*)$");
  private static final Pattern CONDITIONAL = Pattern.compile("如果|如未|如遇|若|应当|应于|应在|须|视为|计划|预计|预定|约定|拟于|将于|尚待"
      + "|不得晚于|不迟于|最晚|截止|\\d{1,2}日(?:前|之前|以内)|验收(?:合格|通过)?后");
  private static final Pattern MILESTONE_FACT = Pattern.compile("已验收|验收合格|验收通过|验收完成|通过验收|实际验收"
      + "|已交付|已交货|已收货|已签收|实际交付|已.{0,30}完成(?:验收|交付)|(?:评审|培训|安装|调试)(?:已完成|通过)");
  private static final Pattern PAYMENT_FACT = Pattern.compile("实际付款|实际支付|实际收款|已付款|已支付|已到账|已结清|已付清"
      + "|已.{0,24}(?:支付|到账|结清|付清)|付款凭证|收款回单");
  private static final Pattern SIGNED = Pattern.compile("签(?:署|订|约)(?:日期|时间)(?:为|是|系)?[:：]?(\\d{4}[年./-]\\d{1,2}[月./-]\\d{1,2})");
  private static final Pattern MONEY = Pattern.compile("(\\d+(?:\\.\\d+)?)(万元|亿元)?");
  private static final Pattern TOTAL_LABEL = Pattern.compile("合同(?:含税)?总(?:价款|价|金额|额)|合同(?:金额|价款)|含税总(?:价|金额)|价款总额");
  private static final Pattern NUMBER_LABEL = Pattern.compile("^合同(?:编号|号|编码):");
  private static final Pattern TITLE_LABEL = Pattern.compile("^合同(?:标题|名称):");
  private final ContractModel modelAccess;
  private final JsonMapper json;
  private final Clock clock;
  private final ContractAgentSessions sessions;
  private final SecretKeySpec harnessReceiptKey = new SecretKeySpec(new SecureRandom().generateSeed(32), "HmacSHA256");

  public ContractIntakeAgent(ContractModel modelAccess, JsonMapper json, Clock clock, ContractAgentSessions sessions) {
    this.modelAccess = modelAccess;
    this.json = json;
    this.clock = clock;
    this.sessions = sessions;
  }

  public AgentResult start(Actor actor, String customer, ExtractionResult result, String instruction, Consumer<ExtractionProgress> progress) {
    sessions.start(result.retryId(), actor.employeeId(), customer);
    sessions.saveSource(result.retryId(), actor.employeeId(), result, true);
    return turn(actor, result, instruction, progress);
  }

  public AgentResult startLocal(Actor actor, String customer, ExtractionResult source) {
    return startLocal(actor, customer, source, businessDate());
  }

  public LocalDate businessDate() { return LocalDate.now(clock); }

  public AgentResult startLocal(Actor actor, String customer, ExtractionResult source, LocalDate reference) {
    sessions.start(source.retryId(), actor.employeeId(), customer, reference);
    return saveLocalResult(actor, source, reference);
  }

  public AgentResult saveLocalResult(Actor actor, ExtractionResult source) {
    return saveLocalResult(actor, source, referenceDate(actor, source.retryId()));
  }

  private AgentResult saveLocalResult(Actor actor, ExtractionResult source, LocalDate reference) {
    replaceSource(actor, source);
    var preview = asOfSigning(ContractIntakeFacts.compact(source.source()), reference);
    var result = new AgentResult(preview, "workstation-local", null, source.retryId(), source.progress(), null, null,
        reference.toString());
    sessions.append(source.retryId(), actor.employeeId(), "", result);
    return result;
  }

  public HarnessWork harnessWork(Actor actor, UUID id) {
    var source = context(actor, id);
    var batches = source.source().batches();
    if (batches.isEmpty()) throw new IllegalStateException("工作站没有识别到可供 Harness 提取的文字");
    var model = modelAccess.route(actor);
    return new HarnessWork(model.id(), model.name(), harnessSystem(referenceDate(actor, id)), batches, source.progress());
  }

  public record DirectWork(ContractModel.DesktopConnection connection, String grant, long expiresAt,
                           String system, String referenceOn, List<TextBatch> batches, ExtractionProgress progress) {}

  public DirectWork directWork(Actor actor, UUID id) {
    var source = context(actor, id);
    if (source.source().batches().isEmpty()) throw new IllegalStateException("工作站没有识别到可供 Harness 提取的文字");
    var connection = modelAccess.desktop(actor, true);
    long expiresAt = clock.instant().plus(java.time.Duration.ofMinutes(30)).getEpochSecond();
    var reference = referenceDate(actor, id);
    return new DirectWork(connection, directGrant(actor, source, connection, expiresAt), expiresAt,
        harnessSystem(reference), reference.toString(), source.source().batches(), source.progress());
  }

  public ContractModel.DesktopConnection directConversation(Actor actor) {
    return modelAccess.desktop(actor, false);
  }

  public AgentResult finishDirect(Actor actor, UUID id, DirectHarnessResult input) {
    var source = context(actor, id);
    var model = modelAccess.desktop(actor, true);
    if (input == null || clock.instant().getEpochSecond() >= input.expiresAt()
        || !matchesReceipt(directGrant(actor, source, model, input.expiresAt()), input.grant()))
      throw new IllegalArgumentException("客户端模型授权已失效，请重新读取原件");
    validateBatchCounts(input.replies(), input.attempted(), source);
    var seen = new LinkedHashSet<Integer>();
    var outputs = new ArrayList<BatchOutput>();
    var receipts = new ArrayList<DirectBatchReceipt>();
    for (var reply : input.replies()) {
      if (reply == null || reply.text() == null || reply.text().isBlank() || reply.text().length() > 64_000
          || !seen.add(reply.index())) throw new IllegalArgumentException("客户端批次结果无效");
      outputs.add(new BatchOutput(harnessBatch(source, reply.index()), reply.text()));
      receipts.add(new DirectBatchReceipt(reply.index(), optionalReceipt(reply.providerModel(), 256),
          optionalReceipt(reply.responseId(), 256)));
    }
    return finishBatches(actor, source, referenceDate(actor, id), outputs, input.attempted(),
        "desktop-harness-direct", model.model(), List.copyOf(receipts));
  }

  private String directGrant(Actor actor, ExtractionResult source, ContractModel.DesktopConnection model, long expiresAt) {
    return sign(List.of("desktop-provider", actor.employeeId(), source.retryId().toString(), model.routeId(),
        model.version(), model.model(), expiresAt, source.source().batches()));
  }

  private static String optionalReceipt(String value, int limit) {
    return value == null || value.isBlank() ? null : ContractFile.text(value, limit);
  }

  public HarnessReply completeHarnessBatch(Actor actor, UUID id, int index, HarnessRequest request) {
    var batch = sessions.sourceBatch(id, actor.employeeId(), index);
    if (request == null || !batch.text().equals(request.input()))
      throw new IllegalArgumentException("Harness 输入与本轮识别原文不一致");
    var model = modelAccess.route(actor);
    if (!model.id().equals(request.modelId())) throw new IllegalStateException("全局模型配置已变更，请重新读取原件");
    var reference = referenceDate(actor, id);
    var prompt = json.writeValueAsString(Map.of("录入基准日", reference.toString(), "原文", batch.text()));
    var text = modelAccess.complete(actor, model, harnessSystem(reference), prompt);
    if (text == null || text.isBlank() || text.length() > 64_000) throw new IllegalStateException("全局模型返回内容无效");
    return new HarnessReply(index, model.id(), model.name(), text,
        harnessReceipt(actor, id, index, model.id(), model.name(), batch.text(), text));
  }

  public AgentResult finishHarness(Actor actor, UUID id, HarnessResult input) {
    var source = context(actor, id);
    var reference = referenceDate(actor, id);
    if (input == null) throw new IllegalArgumentException("Harness 批次结果无效");
    validateBatchCounts(input.replies(), input.attempted(), source);
    var seen = new LinkedHashSet<Integer>();
    var outputs = new ArrayList<BatchOutput>();
    String modelName = null;
    String modelId = null;
    for (var reply : input.replies()) {
      if (reply == null || reply.text() == null || reply.text().length() > 64_000 || reply.modelId() == null
          || reply.modelName() == null || reply.receipt() == null || reply.receipt().length() != 64 || !seen.add(reply.index()))
        throw new IllegalArgumentException("Harness 批次回执无效");
      var batch = harnessBatch(source, reply.index());
      var expected = harnessReceipt(actor, id, reply.index(), reply.modelId(), reply.modelName(), batch.text(), reply.text());
      if (!matchesReceipt(expected, reply.receipt()))
        throw new IllegalArgumentException("Harness 回执与工作站模型结果不一致");
      if (modelId != null && !modelId.equals(reply.modelId())) throw new IllegalArgumentException("Harness 批次使用了不同模型");
      modelId = reply.modelId();
      modelName = reply.modelName();
      outputs.add(new BatchOutput(batch, reply.text()));
    }
    return finishBatches(actor, source, reference, outputs, input.attempted(), "desktop-harness", modelName, null);
  }

  private static void validateBatchCounts(List<?> replies, int attempted, ExtractionResult source) {
    if (replies == null || replies.isEmpty() || replies.size() > attempted || attempted > source.source().batches().size())
      throw new IllegalArgumentException("Harness 批次结果无效");
  }

  private record BatchOutput(TextBatch batch, String text) {}

  private AgentResult finishBatches(Actor actor, ExtractionResult source, LocalDate reference, List<BatchOutput> outputs,
      int attempted, String engine, String modelName, List<DirectBatchReceipt> directBatches) {
    var local = asOfSigning(ContractIntakeFacts.compact(source.source()), reference);
    var notices = new ArrayList<>(local.notices());
    var workItems = new LinkedHashMap<String, FieldEvidence>();
    var previews = new ArrayList<Preview>();
    for (var output : outputs) {
      try {
        previews.add(read(output.text(), output.batch(), reference));
        harnessWorkItems(output.text(), output.batch(), workItems);
      } catch (IllegalArgumentException | tools.jackson.core.JacksonException invalid) {
        notices.add(output.batch().firstSource() + "起的 Harness 批次未返回可核对的结构化结果。");
      }
    }
    if (attempted > outputs.size()) notices.add("部分 Harness 批次未完成，已保留工作站识别结果。");
    if (previews.isEmpty()) throw new IllegalArgumentException("Harness 没有返回可用的结构化结果");
    var enriched = mergeHarness(local, merge(previews, local, notices, source.source().batches()), workItems);
    var result = new AgentResult(enriched, engine, modelName, source.retryId(), source.progress(), null, null,
        reference.toString(), directBatches);
    sessions.append(source.retryId(), actor.employeeId(), "", result);
    return result;
  }

  private LocalDate referenceDate(Actor actor, UUID id) {
    var saved = sessions.referenceDate(id, actor.employeeId());
    return saved == null ? businessDate() : saved;
  }

  private String harnessSystem(LocalDate reference) {
    return "本轮录入基准日为 " + reference + "，时区 " + clock.getZone() + "。\n" + ContractReadingSkill.DESKTOP;
  }

  private static boolean afterReference(String value, LocalDate reference) {
    return value != null && LocalDate.parse(value).isAfter(reference);
  }

  private static Preview asOfSigning(Preview preview, LocalDate reference) {
    var id = preview.candidate();
    if (id == null || !afterReference(id.signedOn(), reference)) return preview;
    var notices = new ArrayList<>(preview.notices());
    notices.add("原件签署栏日期 " + id.signedOn() + " 晚于录入基准日，待核对实际签署日期。");
    var raw = preview.content();
    var schedule = ContractTimeline.calculate(new Schedule(null, raw.milestones(), raw.payments()));
    var content = new Content(raw.summary(), raw.technicalExcerpt(), raw.technicalSource(), schedule.milestones(),
        raw.amount(), raw.currency(), raw.amountSource(), schedule.payments(), raw.deliveryCycle());
    var evidence = preview.evidence().stream().map(item -> "signedOn".equals(item.field())
        ? new FieldEvidence("待核对的签署栏日期", item.source(), item.quote()) : item).toList();
    return new Preview(content, notices, new Candidate(id.number(), id.title(), null), preview.fulfillment(), evidence,
        preview.partyNames());
  }

  private static TextBatch harnessBatch(ExtractionResult source, int index) {
    var batches = source.source().batches();
    if (index < 0 || index >= batches.size()) throw new IllegalArgumentException("Harness 批次不存在");
    return batches.get(index);
  }

  private String harnessReceipt(Actor actor, UUID id, int index, String modelId, String modelName, String input, String text) {
    return sign(List.of(actor.employeeId(), id.toString(), index, modelId, modelName, input, text));
  }

  private static boolean matchesReceipt(String expected, String actual) {
    return actual != null && actual.length() == 64 && MessageDigest.isEqual(
        expected.getBytes(java.nio.charset.StandardCharsets.US_ASCII), actual.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
  }

  private String sign(List<?> data) {
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(harnessReceiptKey);
      return HexFormat.of().formatHex(mac.doFinal(json.writeValueAsBytes(data)));
    } catch (GeneralSecurityException unavailable) {
      throw new IllegalStateException("无法生成工作站识别回执", unavailable);
    }
  }

  private void harnessWorkItems(String reply, TextBatch batch, Map<String, FieldEvidence> items) {
    var sources = batchSources(batch);
    var rows = ContractReadingSkill.readReply(json, reply).path("workItems");
    if (rows.isArray()) for (var row : rows) {
      String item = field(row, "text", 120);
      String source = cite(sources, row, "source");
      String quote = field(row, "quote", 420);
      if (item != null && source != null && quote != null && containsExcerpt(List.of(quote), item)
          && containsExcerpt(sources.getOrDefault(source, List.of()), quote))
        items.putIfAbsent(ContractTimeline.normalized(item), new FieldEvidence(item, source, quote));
    }
  }

  private static Preview mergeHarness(Preview local, Preview inferred, Map<String, FieldEvidence> workItems) {
    var raw = local.content();
    var model = inferred.content();
    var localId = local.candidate() == null ? new Candidate(null, null, null) : local.candidate();
    var modelId = inferred.candidate();
    String signed = prefer(localId.signedOn(), modelId.signedOn());
    var candidate = new Candidate(prefer(localId.number(), modelId.number()), prefer(localId.title(), modelId.title()), signed,
        localId.signedOn() == null ? modelId.signedSource() : localId.signedSource());
    var evidence = new LinkedHashSet<>(local.evidence());
    inferred.evidence().stream().filter(item -> local.evidence().stream().noneMatch(existing -> existing.field().equals(item.field())))
        .forEach(evidence::add);
    String summary = raw.summary();
    var originalItems = summary == null ? 0 : summary.lines().count();
    if (originalItems < 3 && workItems.size() > originalItems) {
      var lines = new ArrayList<String>();
      workItems.values().stream().limit(3).forEach(item -> {
        lines.add((lines.size() + 1) + "、" + item.field());
        evidence.add(new FieldEvidence("主要事项", item.source(), item.quote()));
      });
      summary = String.join("\n", lines);
    }
    var notices = new ArrayList<>(inferred.notices());
    var schedule = ContractTimeline.calculate(new Schedule(signed,
        withActualDates(raw.milestones(), model.milestones(), false, notices),
        withActualDates(raw.payments(), model.payments(), true, notices)));
    var amount = raw.amount() == null ? model : raw;
    var content = new Content(summary, prefer(raw.technicalExcerpt(), model.technicalExcerpt()),
        raw.technicalExcerpt() == null ? model.technicalSource() : raw.technicalSource(), schedule.milestones(),
        amount.amount(), amount.currency(), amount.amountSource(), schedule.payments(), prefer(raw.deliveryCycle(), model.deliveryCycle()));
    return new Preview(content, notices, candidate, inferred.fulfillment(), List.copyOf(evidence), inferred.partyNames());
  }

  private static List<Clause> withActualDates(List<Clause> rows, List<Clause> inferred, boolean payment, List<String> notices) {
    if (rows.isEmpty()) return inferred.stream().limit(8).toList();
    var dated = inferred.stream().filter(row -> row.actualOn() != null).toList();
    if (dated.isEmpty()) return rows;
    return rows.stream().map(row -> {
      if (row.actualOn() != null) return row;
      String stage = stageOf(row.text(), payment);
      boolean uniqueStage = stage != null && rows.stream().filter(item -> stage.equals(stageOf(item.text(), payment))).count() == 1;
      String term = row.due() == null ? null : ContractTimeline.normalized(row.due());
      boolean uniqueTerm = term != null && rows.stream().filter(item -> item.due() != null
          && term.equals(ContractTimeline.normalized(item.due()))).count() == 1;
      var dates = new LinkedHashMap<String, Clause>();
      for (var fact : dated) {
        String proofStage = stageOf(Objects.toString(fact.actualSource(), ""), payment);
        if (stage != null && proofStage != null && !stage.equals(proofStage)) continue;
        boolean sameTerm = uniqueTerm && fact.due() != null && term.equals(ContractTimeline.normalized(fact.due()));
        boolean sameStage = uniqueStage && stage.equals(proofStage == null ? stageOf(fact.text(), payment) : proofStage);
        if (sameTerm || sameStage) dates.putIfAbsent(fact.actualOn(), fact);
      }
      if (dates.size() > 1) notices.add("原件中的「" + row.text() + "」有多个实际日期，已留待核对。");
      if (dates.size() != 1) return row;
      var fact = dates.values().iterator().next();
      return new Clause(row.text(), row.due(), row.source(), row.plannedOn(), fact.actualOn(), fact.actualSource(),
          row.extensionMonths(), row.expectedOn());
    }).toList();
  }

  private static String stageOf(String text, boolean payment) {
    if (payment) {
      if (text.matches(".*(?:质量保证金|质保金).*")) return "质保金";
      if (text.matches(".*(?:预付款|首付款|首款|定金).*")) return "预付款";
      if (text.matches(".*(?:尾款|余款).*")) return "尾款";
      if (text.matches(".*(?:初验款|初步验收款).*")) return "初验款";
      if (text.matches(".*(?:验收|终验).*")) return "验收款";
      if (text.matches(".*(?:交付|交货|到货).*")) return "交付款";
      if (text.contains("进度款")) return "进度款";
      return text.contains("合同付款") ? "合同付款" : null;
    }
    if (text.matches(".*(?:质保|保修).*")) return "质保";
    if (text.contains("评审")) return "评审";
    if (text.matches(".*(?:初验|初步验收|预验收).*")) return "初验";
    if (text.matches(".*(?:验收|终验).*")) return "验收";
    if (text.matches(".*(?:交付|交货|交装|到货).*")) return "交付";
    return null;
  }

  private static String prefer(String local, String inferred) { return local == null ? inferred : local; }

  public String sessionCustomer(Actor actor, UUID id) { return sessions.customer(id, actor.employeeId()); }
  public void associate(Actor actor, UUID id, String customer) { sessions.associate(id, actor.employeeId(), customer); }
  public void replaceSource(Actor actor, ExtractionResult result) {
    sessions.saveSource(result.retryId(), actor.employeeId(), result, true);
  }
  public Session history(Actor actor, UUID id) { return sessions.history(id, actor.employeeId()); }
  public ExtractionResult context(Actor actor, UUID id) { return sessions.source(id, actor.employeeId()); }
  public OcrPage ocrPage(Actor actor, UUID id, int page) {
    if (page < 1) throw new IllegalArgumentException("原文页码无效");
    return sessions.ocrPage(id, actor.employeeId(), page);
  }
  public void saveOcrPage(Actor actor, UUID id, OcrPage page) { sessions.saveOcrPage(id, actor.employeeId(), page); }

  public FollowUpAnswer answer(Actor actor, String customerId, String question, ContractFollowUp.Plan plan) {
    var id = followUpId(actor, plan.contractId(), plan.canEditPlans());
    sessions.ensureFollowUp(id, actor.employeeId(), customerId, plan.contractId());
    return answer(actor, id, question, plan);
  }

  public List<FollowUpMessage> followUpHistory(Actor actor, String contractId) {
    return followUpHistory(actor, contractId, true);
  }

  public List<FollowUpMessage> followUpHistory(Actor actor, String contractId, boolean allNodes) {
    return sessions.followUpTurns(followUpId(actor, contractId, allNodes), actor.employeeId()).stream()
        .filter(turn -> turn.result().answer() != null)
        .map(turn -> new FollowUpMessage(turn.instruction(), turn.result().answer(), turn.recordedAt())).toList();
  }

  private static UUID followUpId(Actor actor, String contractId, boolean allNodes) {
    var name = "contract-follow-up\0" + actor.employeeId() + "\0" + contractId + (allNodes ? "" : "\0finance");
    return UUID.nameUUIDFromBytes(name.getBytes(java.nio.charset.StandardCharsets.UTF_8));
  }

  public FollowUpAnswer answer(Actor actor, UUID id, String question, ContractFollowUp.Plan plan) {
    var prompt = mailuo.workbench.business.contracts.api.ContractFile.text(question, 1000);
    var model = modelAccess.route(actor);
    var history = sessions.history(id, actor.employeeId()).turns();
    var previous = history.stream().filter(item -> item.result().answer() != null).toList();
    var recent = previous.subList(Math.max(0, previous.size() - 3), previous.size()).stream()
        .map(item -> Map.of("问题", item.instruction(), "回答", item.result().answer())).toList();
    var result = modelAccess.complete(actor, model, """
        你是合同履约跟进助手。依据本轮合同资料、当前节点和核对记录回答金额、工作范围及履约问题。解释哪些日期待确认、哪些已超期、下一步由谁核对。
        本轮资料优先于历史回答。字段为空只表示本轮未提供，不能断言数据库或合同原文未登记；不要要求用户重复填写本轮已有的信息。
        以前的回答只用于理解对话，以本轮节点数据为准。区分计划、实际和证据不足。不得宣称已创建、修改或完成系统操作。
        输出简短中文，必要时列步骤。没有证据时指出需要补哪项依据。
        """, json.writeValueAsString(Map.of("合同编号", plan.number(), "合同名称", plan.title(),
          "本轮合同资料", plan.contract() == null ? Map.of() : plan.contract(),
          "本轮可见节点", relevantNodes(plan.nodes(), prompt), "节点总数", plan.nodes().size(),
          "最近问答", recent, "问题", prompt)));
    var answer = clip(result, 4000);
    if (answer == null) throw new IllegalStateException("全局模型未返回可读的跟进说明");
    sessions.append(id, actor.employeeId(), prompt, new AgentResult(null, "global-model", model.name(), id, null, null, answer));
    return new FollowUpAnswer(answer, model.name());
  }

  private static List<ContractFollowUp.Node> relevantNodes(List<ContractFollowUp.Node> nodes, String question) {
    var focus = question.matches(".*(?:收款|回款|付款|尾款|财务).*") ? ContractFollowUp.Kind.PAYMENT
        : question.matches(".*(?:验收|交货|交付).*") ? ContractFollowUp.Kind.DELIVERY
        : question.matches(".*(?:完结|终止).*") ? ContractFollowUp.Kind.CLOSURE : null;
    return nodes.stream().sorted(Comparator.comparing((ContractFollowUp.Node row) -> focus != null && row.kind() != focus)
        .thenComparing(row -> row.actualOn() != null)
        .thenComparing(ContractFollowUp.Node::plannedOn, Comparator.nullsLast(Comparator.naturalOrder())))
        .limit(24).toList();
  }

  public AgentResult retry(Actor actor, ExtractionResult result, ExtractionResult fullSource, String instruction,
      Consumer<ExtractionProgress> progress) {
    if (fullSource == null) sessions.saveSource(result.retryId(), actor.employeeId(), result, false);
    else replaceSource(actor, fullSource);
    return turn(actor, result, instruction, progress);
  }

  public AgentResult turn(Actor actor, ExtractionResult result, String instruction, Consumer<ExtractionProgress> progress) {
    var id = result.retryId();
    var history = sessions.history(id, actor.employeeId()).turns();
    var prompts = history.subList(Math.max(0, history.size() - 5), history.size()).stream()
        .map(SessionTurn::instruction).filter(value -> value != null && !value.isBlank()).toList();
    var previous = history.stream().filter(item -> item.result().preview() != null && "global-model".equals(item.result().engine()))
        .reduce((earlier, later) -> later).map(item -> item.result().preview().content()).orElse(null);
    var priorSummary = previous == null ? "" : Objects.toString(previous.summary(), "");
    var response = extract(actor, result, instruction, prompts, priorSummary, progress);
    sessions.append(id, actor.employeeId(), Objects.toString(clip(instruction, 1000), ""), response);
    return response;
  }

  private AgentResult extract(Actor actor, ExtractionResult result, String instruction, List<String> prompts, String priorSummary,
      Consumer<ExtractionProgress> progress) {
    var reference = businessDate();
    var baseline = asOfSigning(result.source().preview(), reference);
    var notices = new ArrayList<>(baseline.notices());
    var batches = result.source().batches();
    if (batches.isEmpty()) {
      notices.add("未取得供全局模型提取的原文。");
      return finish(result, fallback(baseline, notices), null);
    }
    ContractModel.Route model;
    try {
      model = modelAccess.route(actor);
    } catch (IllegalStateException unavailable) {
      notices.add(unavailable.getMessage());
      return finish(result, fallback(baseline, notices), null);
    }

    var drafts = new ArrayList<Preview>();
    for (int i = 0; i < batches.size(); i++) {
      var batch = batches.get(i);
      var original = result.progress();
      progress.accept(original.batch("agent", i + 1, batches.size(), List.of()));
      try {
        var request = json.writeValueAsString(Map.of("本轮提取重点", Objects.toString(clip(instruction, 1000), ""),
            "前序提取重点", prompts, "上轮摘要（辅助定位，证据以原文为准）", priorSummary, "原文", batch.text()));
        drafts.add(read(modelAccess.complete(actor, model, ContractReadingSkill.EXTRACT, request), batch, reference));
      } catch (IllegalStateException | IllegalArgumentException | tools.jackson.core.JacksonException unavailable) {
        notices.add(batch.firstSource().equals(batch.lastSource()) ? batch.firstSource() + "的模型提取未完成"
            : batch.firstSource() + "至" + batch.lastSource() + "的模型提取未完成");
      }
    }
    if (drafts.isEmpty()) {
      notices.add("全局模型没有返回可用结果，请检查模型配置、额度或调用记录。");
      return finish(result, fallback(baseline, notices), null);
    }
    var preview = merge(drafts, baseline, notices, batches);
    return finish(result, preview, model.name());
  }

  private static AgentResult finish(ExtractionResult result, Preview preview, String modelName) {
    return new AgentResult(preview, modelName == null ? "workstation-text" : "global-model", modelName,
        result.retryId(), result.progress());
  }

  private static Preview fallback(Preview baseline, List<String> notices) {
    var raw = baseline.content();
    var candidate = baseline.candidate();
    var schedule = ContractTimeline.calculate(new Schedule(candidate == null ? null : candidate.signedOn(),
        raw.milestones().stream().filter(row -> row.source() != null).toList(),
        raw.payments().stream().filter(row -> row.source() != null).toList()));
    return new Preview(new Content(null, raw.technicalSource() == null ? null : raw.technicalExcerpt(), raw.technicalSource(),
        schedule.milestones(), raw.amountSource() == null ? null : raw.amount(),
        raw.amountSource() == null ? null : raw.currency(), raw.amountSource(), schedule.payments(), null),
        notices, candidate);
  }

  private static Map<String, List<String>> batchSources(TextBatch batch) {
    var source = new LinkedHashMap<String, List<String>>();
    for (String line : batch.text().lines().toList()) {
      var marker = MARKER.matcher(line);
      if (marker.matches()) source.computeIfAbsent(ContractTimeline.normalized(marker.group(1)), ignored -> new ArrayList<>()).add(marker.group(2));
    }
    return source;
  }

  private Preview read(String reply, TextBatch batch, LocalDate reference) {
    var source = batchSources(batch);
    var root = ContractReadingSkill.readReply(json, reply);
    var model = root.path("content");
    if (!model.isObject()) throw new IllegalArgumentException("合同模型没有返回结构化数据");
    var id = root.path("candidate");
    var signedSource = cite(source, id, "signedSource");
    var signedOn = verifiedSignedDate(field(id, "signedOn", 30), source.getOrDefault(signedSource, List.of()));
    if (signedOn == null) {
      var dates = new LinkedHashMap<String, String>();
      source.forEach((key, lines) -> {
        var match = SIGNED.matcher(ContractTimeline.normalized(String.join("", lines)));
        while (match.find()) {
          var value = ContractTimeline.dateIn(match.group(1));
          if (value != null) dates.putIfAbsent(value, key);
        }
      });
      if (dates.size() == 1) {
        signedOn = dates.keySet().iterator().next();
        signedSource = dates.get(signedOn);
      }
    }
    var notices = new ArrayList<String>();
    if (afterReference(signedOn, reference)) {
      notices.add("签署栏日期 " + signedOn + " 晚于录入基准日，待核对实际签署日期。");
      signedOn = null;
      signedSource = null;
    }
    var number = field(id, "number", 128);
    var title = field(id, "title", 200);
    var originalNumber = literalIdentity(source, number, NUMBER_LABEL, true);
    var originalTitle = literalIdentity(source, title, TITLE_LABEL, false);
    if (number != null && originalNumber == null) notices.add("模型给出的合同编号无法与原文对应，请核对。");
    if (title != null && originalTitle == null) notices.add("模型给出的合同标题无法与原文对应，请核对。");
    var signed = new Candidate(originalNumber, originalTitle, signedOn, signedOn == null ? null : signedSource);
    var amountSource = cite(source, model, "amountSource");
    var amount = field(model, "amount", 32);
    var currency = field(model, "currency", 3);
    if (!verifiedMoney(amount, source.getOrDefault(amountSource, List.of())) || currency == null
        || !java.util.Currency.getAvailableCurrencies().stream().map(java.util.Currency::getCurrencyCode).toList().contains(currency)) {
      amount = null;
      currency = null;
      amountSource = null;
    }
    var technicalSource = cite(source, model, "technicalSource");
    var technical = field(model, "technicalExcerpt", 1800);
    if (technical != null && !containsExcerpt(source.getOrDefault(technicalSource, List.of()), technical)) {
      notices.add("模型给出的技术摘录无法与所引原文对应，请核对。");
      technical = null;
    }
    var delivery = field(model, "deliveryCycle", 700);
    var deliverySource = cite(source, model, "deliverySource");
    if (delivery != null && !containsExcerpt(source.getOrDefault(deliverySource, List.of()), delivery)) delivery = null;
    var parsed = new Content(field(model, "summary", 550), technical,
        technical == null ? null : technicalSource, clauses(model.path("milestones"), source, notices, reference, MILESTONE_FACT),
        amount, currency, amountSource, clauses(model.path("payments"), source, notices, reference, PAYMENT_FACT), delivery);
    var evidence = new ArrayList<FieldEvidence>();
    if (delivery != null) evidence.add(new FieldEvidence("deliveryCycle", deliverySource, delivery));
    var party = root.path("partyA");
    var partyName = field(party, "name", 200);
    var partySource = cite(source, party, "source");
    var partyQuote = field(party, "quote", 500);
    var names = List.<String>of();
    if (partyName != null && partyQuote != null && containsExcerpt(source.getOrDefault(partySource, List.of()), partyQuote)) {
      var quote = partyQuote.lines().map(line -> "[" + partySource + "] " + line).collect(java.util.stream.Collectors.joining("\n"));
      if (ContractPartyNames.extract(List.of(new TextBatch(partySource, partySource, quote))).stream()
          .anyMatch(name -> ContractTimeline.normalized(name).equals(ContractTimeline.normalized(partyName)))) {
        names = List.of(partyName);
        evidence.add(new FieldEvidence("partyA", partySource, partyQuote));
      }
    }
    return new Preview(parsed, notices, signed, fulfillment(root.path("fulfillment"), source, reference), evidence, names);
  }

  private List<Clause> clauses(JsonNode rows, Map<String, List<String>> source, List<String> notices, LocalDate reference, Pattern fact) {
    var result = new ArrayList<Clause>();
    if (rows.isArray()) for (var row : rows) {
      var citation = cite(source, row, "source");
      var term = field(row, "quote", 1000);
      if (term == null) term = field(row, "text", 500);
      var due = field(row, "due", 250);
      if (term != null && !containsExcerpt(source.getOrDefault(citation, List.of()), term)) {
        notices.add("有付款、交付或验收条款无法与所引原文对应，已留待核对。");
        term = null;
      }
      if (due != null && (term == null || !ContractTimeline.normalized(term).contains(ContractTimeline.normalized(due)))) {
        notices.add("有约定期限无法与条款原文对应，已留待核对。");
        due = null;
      }
      if (due == null && term != null) due = ContractTimeline.relativeTerm(term);
      var actualSource = cite(source, row, "actualSource");
      var actualQuote = field(row, "actualQuote", 320);
      var proof = evidence(source, actualSource, actualQuote);
      String claimed = field(row, "actualOn", 24);
      var actual = proof != null && fact.matcher(proof).find() && Objects.equals(ContractTimeline.dateIn(proof), claimed)
          ? claimed : null;
      if (afterReference(actual, reference)) {
        notices.add("所引实际日期 " + actual + " 晚于录入基准日，已留待核对。");
        actual = null;
      }
      if (term != null || actual != null)
        result.add(new Clause(term == null ? actualQuote : term, due, term == null ? actualSource : citation,
            null, actual, actual == null ? null : clip(actualSource + "：" + actualQuote, 240)));
    }
    return result;
  }

  private static String literalIdentity(Map<String, List<String>> source, String value, Pattern label, boolean labeledOnly) {
    if (value == null) return null;
    String expected = ContractTimeline.normalized(value);
    for (var lines : source.values()) for (var line : lines) {
      var text = ContractTimeline.normalized(line);
      var matcher = label.matcher(text);
      if (matcher.find() ? text.substring(matcher.end()).equals(expected) : !labeledOnly && text.equals(expected))
        return value;
    }
    return null;
  }

  private static boolean containsExcerpt(List<String> lines, String excerpt) {
    return ContractTimeline.normalized(String.join("", lines)).contains(ContractTimeline.normalized(excerpt));
  }

  private FulfillmentSuggestion fulfillment(JsonNode value, Map<String, List<String>> sources, LocalDate reference) {
    var source = cite(sources, value, "source");
    var original = field(value, "quote", 320);
    var quote = evidence(sources, source, original);
    if (quote == null) return null;
    var status = switch (value.path("status").asText("")) {
      case "COMPLETED" -> quote.matches(".*(?:合同|全部义务|双方义务).*(?:已履行完毕|已完结|已履行完成|均已履行).*")
          || quote.matches(".*(?:终验|最终验收).*(?:已结清|已付清).*") ? Status.COMPLETED : null;
      case "TERMINATED" -> quote.matches(".*(?:已终止|已解除).*") ? Status.TERMINATED : null;
      case "IN_PROGRESS" -> quote.matches(".*(?:正在履行|履行中|已开始履行).*") ? Status.IN_PROGRESS : null;
      case "PENDING" -> quote.matches(".*(?:尚未开始履行|尚未开工).*") ? Status.PENDING : null;
      default -> null;
    };
    var when = ContractTimeline.dateIn(quote);
    return status == null || afterReference(when, reference) ? null
        : new FulfillmentSuggestion(status, when, source, original);
  }

  private static Preview merge(List<Preview> drafts, Preview baseline, List<String> notices, List<TextBatch> batches) {
    drafts.stream().flatMap(draft -> draft.notices().stream()).distinct().forEach(notices::add);
    var ids = drafts.stream().map(Preview::candidate).toList();
    var raw = baseline.candidate();
    var signed = unique(ids, Candidate::signedOn, raw == null ? null : raw.signedOn(), notices, "签署日期");
    var candidate = new Candidate(unique(ids, Candidate::number, raw == null ? null : raw.number(), notices, "合同编号"),
        unique(ids, Candidate::title, raw == null ? null : raw.title(), notices, "合同标题"), signed,
        ids.stream().filter(id -> signed != null && signed.equals(id.signedOn())).map(Candidate::signedSource)
            .filter(Objects::nonNull).findFirst().orElse(null));
    var content = drafts.stream().map(Preview::content).toList();
    var amount = unique(content, row -> row.amount() == null ? null : new BigDecimal(row.amount()).stripTrailingZeros().toPlainString() + " " + row.currency(),
        null, notices, "合同总金额");
    var match = content.stream().filter(row -> row.amount() != null
        && (new BigDecimal(row.amount()).stripTrailingZeros().toPlainString() + " " + row.currency()).equals(amount)).findFirst()
        .orElse(content.stream().anyMatch(row -> row.amount() != null) ? null : baseline.content());
    var schedule = ContractTimeline.calculate(new Schedule(signed, combine(content, Content::milestones), combine(content, Content::payments)));
    var tentative = drafts.stream().map(Preview::fulfillment).filter(Objects::nonNull).toList();
    var terminal = tentative.stream().filter(item -> item.status() == Status.COMPLETED || item.status() == Status.TERMINATED).toList();
    var relevant = terminal.isEmpty() ? tentative : terminal;
    var status = unique(relevant, item -> item.status().name(), null, notices, "履约状态");
    var disposition = relevant.stream().filter(item -> item.status().name().equals(status)).findFirst().orElse(null);
    var summary = join(content, Content::summary, 650);
    var evidence = new ArrayList<>(drafts.stream().flatMap(draft -> draft.evidence().stream()).distinct().toList());
    addEvidence(evidence, batches, "number", null, candidate.number(),
        (line, value) -> NUMBER_LABEL.matcher(ContractTimeline.normalized(line)).replaceFirst("").equals(ContractTimeline.normalized(value)));
    addEvidence(evidence, batches, "title", null, candidate.title(),
        (line, value) -> TITLE_LABEL.matcher(ContractTimeline.normalized(line)).replaceFirst("").equals(ContractTimeline.normalized(value)));
    addEvidence(evidence, batches, "signedOn", candidate.signedSource(), candidate.signedOn(),
        (line, value) -> verifiedSignedDate(value, List.of(line)) != null);
    if (match != null) addEvidence(evidence, batches, "amount", match.amountSource(), match.amount(),
        (line, value) -> verifiedMoney(value, List.of(line)));
    var partyNames = drafts.stream().flatMap(draft -> draft.partyNames().stream()).distinct().toList();
    return new Preview(new Content(summary, join(content, Content::technicalExcerpt, 12000), join(content, Content::technicalSource, 240),
        schedule.milestones(), match == null ? null : match.amount(), match == null ? null : match.currency(),
        match == null ? null : match.amountSource(), schedule.payments(), join(content, Content::deliveryCycle, 4000)), notices, candidate,
        disposition, evidence, partyNames);
  }

  private static void addEvidence(List<FieldEvidence> fields, List<TextBatch> batches, String field, String source,
      String value, java.util.function.BiPredicate<String, String> matches) {
    if (value == null) return;
    for (var batch : batches) for (var raw : batch.text().lines().toList()) {
      var line = MARKER.matcher(raw);
      if (line.matches() && (source == null || source.equals(line.group(1))) && matches.test(line.group(2), value)) {
        fields.add(new FieldEvidence(field, line.group(1), clip(line.group(2), 500)));
        return;
      }
    }
  }

  private static List<Clause> combine(List<Content> parts, Function<Content, List<Clause>> field) {
    var unique = new LinkedHashMap<String, Clause>();
    for (var part : parts) for (var row : field.apply(part)) {
      var key = ContractTimeline.normalized(row.text()).replaceAll("[。，、；:：]", "");
      unique.merge(key, row, ContractIntakeAgent::combineClause);
    }
    return List.copyOf(unique.values());
  }

  private static Clause combineClause(Clause before, Clause after) {
    boolean conflict = before.actualOn() != null && after.actualOn() != null && !before.actualOn().equals(after.actualOn());
    return new Clause(before.text(), before.due() == null ? after.due() : before.due(),
        before.source() == null ? after.source() : before.source(), null,
        conflict ? null : before.actualOn() == null ? after.actualOn() : before.actualOn(),
        conflict ? null : before.actualOn() == null ? after.actualSource() : before.actualSource());
  }

  private static <T> String unique(List<T> input, Function<T, String> value, String fallback, List<String> notices, String name) {
    var values = input.stream().map(value).filter(Objects::nonNull).distinct().toList();
    if (values.size() > 1) {
      notices.add("模型提取到不同的" + name + "，请核对原文。");
      return null;
    }
    return values.isEmpty() ? fallback : values.getFirst();
  }

  private static String join(List<Content> rows, Function<Content, String> key, int max) {
    return clip(String.join("\n", rows.stream().map(key).filter(Objects::nonNull).distinct().toList()), max);
  }

  private static String cite(Map<String, List<String>> source, JsonNode row, String key) {
    var value = field(row, key, 240);
    return value != null && source.containsKey(ContractTimeline.normalized(value)) ? ContractTimeline.normalized(value) : null;
  }

  private static String evidence(Map<String, List<String>> sources, String cite, String raw) {
    if (cite == null || raw == null) return null;
    var quote = ContractTimeline.normalized(raw);
    if (quote.length() < 8) return null;
    return sources.getOrDefault(cite, List.of()).stream().map(ContractTimeline::normalized)
        .filter(line -> line.contains(quote) && !CONDITIONAL.matcher(line).find()).map(line -> quote).findFirst().orElse(null);
  }

  private static String verifiedSignedDate(String date, List<String> lines) {
    if (date == null || !date.matches("\\d{4}-\\d{2}-\\d{2}")) return null;
    var pieces = date.split("-");
    var pattern = Pattern.compile("签(?:署|订|约)(?:日期|时间)(?:为|是|系)?[:：]?" + pieces[0]
        + "[年./-]0?" + Integer.parseInt(pieces[1]) + "[月./-]0?" + Integer.parseInt(pieces[2]) + "(?!\\d)");
    try {
      LocalDate.parse(date);
      return pattern.matcher(ContractTimeline.normalized(String.join("", lines))).find() ? date : null;
    } catch (java.time.DateTimeException invalid) { return null; }
  }

  private static boolean verifiedMoney(String amount, List<String> lines) {
    if (amount == null || !amount.matches("\\d{1,24}(?:\\.\\d{1,4})?$") || new BigDecimal(amount).precision() > 24) return false;
    var expected = new BigDecimal(amount);
    for (String line : lines) {
      var normalized = ContractTimeline.normalized(line).replace(",", "");
      if (!TOTAL_LABEL.matcher(normalized).find()) continue;
      var number = MONEY.matcher(normalized);
      while (number.find()) {
        var units = Objects.toString(number.group(2), "");
        var read = new BigDecimal(number.group(1)).scaleByPowerOfTen(units.equals("万元") ? 4 : units.equals("亿元") ? 8 : 0);
        if (read.compareTo(expected) == 0) return true;
      }
    }
    return false;
  }

  private static String field(JsonNode source, String key, int limit) {
    return clip(source.path(key).asText(null), limit);
  }

  private static String clip(String value, int limit) {
    if (value == null || value.isBlank() || value.indexOf('\0') >= 0) return null;
    var clean = value.strip();
    return clean.substring(0, Math.min(clean.length(), limit)).strip();
  }
}

