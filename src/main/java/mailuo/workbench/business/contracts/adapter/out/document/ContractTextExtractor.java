package mailuo.workbench.business.contracts.adapter.out.document;

import mailuo.workbench.business.contracts.application.ContractTimeline;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.zip.ZipFile;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import mailuo.workbench.business.contracts.api.ContractIntake.Clause;
import mailuo.workbench.business.contracts.api.ContractIntake.Candidate;
import mailuo.workbench.business.contracts.api.ContractIntake.AgentSource;
import mailuo.workbench.business.contracts.api.ContractIntake.Content;
import mailuo.workbench.business.contracts.api.ContractIntake.Preview;
import mailuo.workbench.business.contracts.api.ContractIntake.TextBatch;
import mailuo.workbench.business.contracts.api.ContractIntake.ExtractionProgress;
import mailuo.workbench.business.contracts.api.ContractIntake.FieldEvidence;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.text.PDFTextStripper;

/** 从原文提取候选条款，日期保留原文，录入人核对后提交。 */
final class ContractTextExtractor {
  private static final int MAX_XML_BYTES = 8 * 1024 * 1024;
  private static final int MAX_TEXT_BYTES = 2 * 1024 * 1024;
  private static final int AGENT_BATCH_CHARS = 24_000;
  private static final Pattern HEADING = Pattern.compile("^(第[一二三四五六七八九十百零0-9]+条|[一二三四五六七八九十]+[、．.])");
  private static final Pattern WORK = Pattern.compile("服务内容|服务范围|服务标准|售后服务|工作范围|项目内容|采购内容|供货范围|技术要求|技术条款|技术方案|技术标准|技术规格|技术参数|验收标准|技术指标|系统功能");
  private static final Pattern SCHEDULE = Pattern.compile("签订|签署|签约|开工|生效|启动|进场|交付|交货|发货|验收|安装|调试|上线|工期|履约期限|完成|付款|质保");
  private static final Pattern DELIVERY = Pattern.compile("交[付货](周期|期限|时间|日期)|交货期|供货周期|发货|交付|交货|工期|服务期限");
  private static final Pattern PAYMENT = Pattern.compile("付款|支付|结算|首款|预付款|定金|进度款|到货款|验收款|尾款|质保金|分期|余款");
  private static final Pattern ACCEPTANCE = Pattern.compile("验收|交验|终验|初验");
  private static final Pattern WRAPPED_TERM = Pattern.compile(
      "(后|之日起)\\h*\\R\\h*(?:后\\h*)?(?=[0-9一二三四五六七八九十百两]+\\h*(?:个)?\\h*(?:工作日|日历天|天|日|周|月|年))");
  private static final Pattern PRICE = Pattern.compile("金额|价款|价格|单价|总价|费用|人民币|美元|欧元|[0-9]\\s*(?:万)?元");
  private static final Pattern SIGNATURE = Pattern.compile("签字|签章|盖章|签(?:署|订|约)(?:日期|时间)|授权代表");
  private static final Pattern RISKY_FACT = Pattern.compile("金额|价款|总价|[¥￥]|[0-9]\\s*(?:万)?元|[0-9]{4}\\s*[年./-]|日期");
  private static final Pattern TABLE_COLUMN = Pattern.compile("序号|规格|型号|数量|单位|单价|税率|金额|合计|起止日期|进度");
  private static final Pattern CONTRACT_NUMBER = Pattern.compile("^合同(?:编号|号|编码)\\s*[:：]\\s*([^\\s：:]{1,128})$");
  private static final String NAME_VALUE = "\\h*[:：]?\\h*(.{0,200})$";
  private static final Pattern CONTRACT_NAME = Pattern.compile("^合\\h*同\\h*(?:标\\h*题|名\\h*称)" + NAME_VALUE);
  private static final Pattern PROJECT_NAME = Pattern.compile(
      "^(?:(?:委托开发|采购|建设|研发|服务)?项\\h*目|课\\h*题)\\h*名\\h*称" + NAME_VALUE);
  private static final Pattern HEADER_TITLE = Pattern.compile("^[^：:，。；]{0,194}(?:合同|协议)(?:书)?(?:\\([^()]{1,30}\\))?$");
  private static final Pattern GENERIC_TITLE = Pattern.compile(
      "(?:(?:委托|合作)?技术(?:开发|服务|咨询|转让|许可)(?:\\((?:委托|合作)\\))?|(?:设备|服务)?采购|"
          + "买卖|供货|销售|加工|服务|租赁|工程|建设工程|施工|框架|劳务|委托|承揽|补充|保密)?(?:合同|协议)(?:书)?"
          + "(?:\\((?:委托|合作)\\))?");
  private static final Pattern NAME_STOP = Pattern.compile(
      "^(?:甲方|乙方|委托方|受托方|签订|签署|日期|合同编号|合同类型|合同金额|编号|联系人|单位名称|地址|联系方式)"
          + "(?:[:：\\s]|$)");
  private static final Pattern SIGNED_DATE = Pattern.compile(
      "签(?:署|订|约)(?:日期|时间|日)\\s*[:：]?\\s*([0-9]{4})\\s*[年./-]\\s*([0-9]{1,2})\\s*[月./-]\\s*([0-9]{1,2})(?![0-9])\\s*日?");
  private static final Pattern DUE = Pattern.compile(
      "\\d{4}\\s*[年./-]\\s*\\d{1,2}\\s*[月./-]\\s*\\d{1,2}\\s*日?|\\d{1,2}月\\s*\\d{1,2}日"
          + "|(?:(?:合同)?签[署订约]|生效|交货|交付|到货|验收(?:合格|通过)?|收到发票|发票送达|质保期满|开工|上线)"
          + "\\s*(?:之日起|之后|后|起)?\\s*(?:[0-9一二三四五六七八九十百两]+\\s*(?:个)?\\s*(?:工作日|日历天|天|日|周|月|年)\\s*(?:内|前|后)?|(?:前|后))"
          + "|[0-9一二三四五六七八九十百两]+\\s*(?:个)?\\s*(?:工作日|日历天|天|日|周|月|年)\\s*(?:内|前|后)");
  private static final String CURRENCY = "人民币|美元|欧元|CNY|RMB|USD|EUR|[¥￥]";
  private static final String MONEY = "(" + CURRENCY + ")?\\s*([0-9]+(?:[,，][0-9]+)*(?:\\.[0-9]{1,4})?)"
      + "(?![0-9.]|[,，][0-9])\\s*(亿元|万元|元|" + CURRENCY + ")?";
  private static final Pattern TOTAL = Pattern.compile(
      "(?:合同(?:含税)?总(?:价款|价|金额|额|费用)|合同(?:金额|价款)|含税总(?:价|金额)|价款总额)"
          + "(?:[ \\t]*[（(]含税[）)])?[ \\t]*(?:[：:=]|为)?[ \\t]*"
          + "([^。；;\\n]{0,220}(?:\\n[ \\t]*[（(]?小写[^。；;\\n]{0,80})?)");
  private static final Pattern SMALL_MONEY = Pattern.compile("小写[）)\\s：:＝=]*" + MONEY, Pattern.CASE_INSENSITIVE);
  private static final Pattern DIRECT_MONEY = Pattern.compile("(?:" + MONEY + ")", Pattern.CASE_INSENSITIVE);
  private static final Pattern WORK_PREFIX = Pattern.compile("^\\s*(?:第[一二三四五六七八九十0-9]+条|\\(?[0-9]+(?:\\.[0-9]+)*[)）.、]|[一二三四五六七八九十]+[、.])\\s*");
  private static final List<Pattern> MAIN_WORK = List.of(
      Pattern.compile("整体调试与交付|交付系统应|完成.{0,36}(?:交付|交货)|采购内容[:：]|服务内容[:：]|供货范围[:：]|合同标的[:：]"),
      Pattern.compile("采取.{0,24}验收|完成.{0,24}验收|验收方式(?:为|[:：])|验收标准[:：]"),
      Pattern.compile("提供.{0,28}(?:培训|维护|技术服务)|质保期(?:为|[:：])|售后服务[:：]"));

  private record Line(String text, String source) {}
  private record DocumentName(String value, Line citation) {}
  private record Amount(String number, String currency, String source, String quote) {}
  private final ContractScanOcr ocr;

  ContractTextExtractor() {
    this(null);
  }

  ContractTextExtractor(ContractScanOcr ocr) {
    this.ocr = ocr;
  }

  AgentSource analyze(String extension, Path file, boolean includeText) {
    var notices = new ArrayList<String>();
    List<Line> lines;
    try {
      if (extension.equals("pdf")) {
        var reading = readPdf(file, null, List.of(), progress -> {});
        return analyzePages(reading.pages(), reading.notices(), includeText);
      }
      lines = switch (extension) {
        case "docx" -> word(file);
        default -> lines(text(file, notices), "第%d行");
      };
    } catch (IOException | XMLStreamException failure) {
      lines = List.of();
      notices.add("原件文字无法读取。请对照原件填写，或更换可复制文字的文件。");
    }
    return analyzeLines(lines, notices, includeText);
  }

  AgentSource analyzePages(Map<Integer, String> pages, List<String> notices, boolean includeText) {
    var lines = new ArrayList<Line>();
    new TreeMap<>(pages).forEach((page, text) -> {
      for (String line : text.split("\\R"))
        if (!line.isBlank()) lines.add(new Line(clean(line), "第" + page + "页"));
    });
    return analyzeLines(lines, new ArrayList<>(notices), includeText);
  }

  private AgentSource analyzeLines(List<Line> lines, List<String> notices, boolean includeText) {
    if (lines.isEmpty() && notices.stream().noneMatch(notice -> notice.startsWith("原件文字无法读取")))
      notices.add("未识别到文字。扫描件可保留为原件，请对照原件填写。");

    var clauses = sections(lines);
    var work = new ArrayList<Line>();
    var milestones = new LinkedHashSet<Clause>();
    var payments = new LinkedHashSet<Clause>();
    var deliveries = new ArrayList<Line>();
    var amounts = new LinkedHashMap<String, Amount>();
    for (var clause : clauses) {
      String text = WRAPPED_TERM.matcher(clause.text()).replaceAll("$1");
      String[] sentences = text.split("[\\n。；;]");
      if (WORK.matcher(text).find()) {
        String excerpt = String.join("\n", java.util.Arrays.stream(sentences).filter(sentence -> !sentence.isBlank()
            && !PAYMENT.matcher(sentence).find() && !PRICE.matcher(sentence).find()).toList());
        if (!excerpt.isBlank()) work.add(new Line(excerpt, clause.source()));
      }
      if (DELIVERY.matcher(text).find()) deliveries.add(clause);
      for (String line : sentences) {
        if (line.isBlank()) continue;
        var dates = DUE.matcher(line);
        String relative = ContractTimeline.relativeTerm(line);
        String due = relative != null ? relative : dates.find() ? dates.group() : null;
        boolean payment = PAYMENT.matcher(line).find();
        if (payment)
          payments.add(new Clause(clip(line, 1000), due, clause.source()));
        if ((due != null && (SCHEDULE.matcher(line).find() || relative != null))
            || (!payment && ACCEPTANCE.matcher(line).find()))
          milestones.add(new Clause(clip(line, 1000), due, clause.source()));
      }
      total(clause, amounts);
    }
    Amount amount = amounts.size() == 1 ? amounts.values().iterator().next() : null;
    if (amounts.size() > 1) notices.add("原件中出现多个候选总价，请核对金额及币种。");
    var content = new Content(mainWork(clauses, work), join(work, 12000, 2400),
        work.isEmpty() ? null : clip(String.join("、", work.stream().map(Line::source).distinct().toList()), 240),
        List.copyOf(milestones), amount == null ? null : amount.number(), amount == null ? null : amount.currency(),
        amount == null ? null : amount.source(), List.copyOf(payments), join(deliveries, 4000, 700));
    var evidence = new ArrayList<FieldEvidence>();
    if (amount != null) evidence.add(new FieldEvidence("amount", amount.source(), amount.quote()));
    var candidate = identity(lines, notices, evidence);
    var batches = includeText ? agentBatches(lines) : List.<TextBatch>of();
    return new AgentSource(new Preview(content, List.copyOf(notices), candidate, null, evidence), batches);
  }

  private static String mainWork(List<Line> clauses, List<Line> work) {
    var sentences = clauses.stream().flatMap(clause -> java.util.Arrays.stream(clause.text().split("[\\n。；;]")))
        .map(sentence -> WORK_PREFIX.matcher(sentence.strip()).replaceFirst(""))
        .map(sentence -> sentence.replaceFirst("^.{1,8}[，,]并(?=于|在)", ""))
        .filter(sentence -> sentence.length() >= 10 && !PAYMENT.matcher(sentence).find() && !PRICE.matcher(sentence).find())
        .toList();
    var items = new LinkedHashSet<String>();
    for (var category : MAIN_WORK)
      sentences.stream().filter(sentence -> !items.contains(sentence) && category.matcher(sentence).find())
          .findFirst().ifPresent(items::add);
    if (items.isEmpty()) sentences.stream().filter(sentence -> WORK.matcher(sentence).find()
        && sentence.matches(".*(?:[:：]|应|须|提供|包括|完成|负责).+")).limit(3).forEach(items::add);
    if (items.isEmpty() && !work.isEmpty())
      work.stream().map(line -> line.text().lines().filter(sentence -> sentence.length() >= 10).findFirst().orElse(""))
          .filter(sentence -> !sentence.isBlank()).limit(3).forEach(items::add);
    var summary = new ArrayList<String>();
    for (String item : items) summary.add((summary.size() + 1) + "、" + clip(item, 120) + (item.length() > 120 ? "…" : ""));
    return summary.isEmpty() ? null : String.join("\n", summary);
  }

  private static List<TextBatch> agentBatches(List<Line> lines) {
    var batches = new ArrayList<TextBatch>();
    var text = new StringBuilder();
    String first = null;
    String last = null;
    for (var line : lines) {
      String prefix = "[" + line.source() + "] ";
      String value = line.text();
      for (int offset = 0; offset < value.length(); ) {
        int end = Math.min(value.length(), offset + AGENT_BATCH_CHARS - prefix.length() - 1);
        if (end < value.length() && Character.isHighSurrogate(value.charAt(end - 1))) end--;
        if (text.length() + prefix.length() + end - offset + 1 > AGENT_BATCH_CHARS) {
          batches.add(new TextBatch(first, last, text.toString()));
          text.setLength(0);
          first = null;
        }
        if (first == null) first = line.source();
        last = line.source();
        text.append(prefix).append(value, offset, end).append('\n');
        offset = end;
      }
    }
    if (!text.isEmpty()) batches.add(new TextBatch(first, last, text.toString()));
    return List.copyOf(batches);
  }

  private static Candidate identity(List<Line> lines, List<String> notices, List<FieldEvidence> evidence) {
    var numbers = new LinkedHashSet<String>();
    var dates = new LinkedHashMap<String, Line>();
    for (var line : lines) {
      var number = CONTRACT_NUMBER.matcher(line.text());
      if (number.matches()) numbers.add(number.group(1));
    }
    boolean invalidDate = false;
    for (var line : lines) {
      var signed = SIGNED_DATE.matcher(line.text());
      while (signed.find()) {
        try {
          var date = LocalDate.of(Integer.parseInt(signed.group(1)), Integer.parseInt(signed.group(2)),
              Integer.parseInt(signed.group(3)));
          if (date.getYear() > 0) dates.putIfAbsent(date.toString(), new Line(signed.group(), line.source()));
        } catch (DateTimeException invalid) {
          invalidDate = true;
        }
      }
    }
    if (invalidDate) notices.add("原件中的签署日期无法校验，请核对后填写。");
    String signed = single(new LinkedHashSet<>(dates.keySet()), "签署日期", notices);
    String source = signed == null ? null : dates.get(signed).source();
    if (signed != null) evidence.add(new FieldEvidence("signedOn", source, dates.get(signed).text()));
    return new Candidate(single(numbers, "合同编号", notices), documentTitle(lines, notices, evidence), signed, source);
  }

  private static String documentTitle(List<Line> lines, List<String> notices, List<FieldEvidence> evidence) {
    var official = namedFields(lines, CONTRACT_NAME);
    var projects = namedFields(lines, PROJECT_NAME);
    var cover = lines.stream().limit(16).takeWhile(line -> !HEADING.matcher(line.text()).find())
        .filter(line -> !NAME_STOP.matcher(line.text()).find()
            && !CONTRACT_NAME.matcher(line.text()).matches() && !PROJECT_NAME.matcher(line.text()).matches()
            && HEADER_TITLE.matcher(ContractTimeline.normalized(line.text())).matches())
        .map(line -> new DocumentName(line.text(), line)).toList();
    var titles = concreteTitles(official);
    if (titles.isEmpty()) titles = concreteTitles(cover);
    boolean verifiedTitle = !titles.isEmpty();
    if (titles.isEmpty()) titles = official.stream().filter(name -> !genericTitle(name)).toList();
    if (titles.size() > 1) {
      notices.add("原件中出现多个候选合同名称，请核对后填写。");
      return null;
    }

    var contract = titles.isEmpty() ? java.util.stream.Stream.concat(official.stream(), cover.stream())
        .filter(ContractTextExtractor::genericTitle).findFirst().orElse(null) : titles.getFirst();
    if (contract == null) return null;
    var project = projects.size() == 1 ? projects.getFirst() : null;
    if (project == null && genericTitle(contract)) {
      notices.add(projects.isEmpty() ? "原件中只识别到合同类型，请核对项目名称。"
          : "原件中出现多个候选项目名称，请核对后填写合同名称。");
      return null;
    }

    String title = contract.value();
    boolean typeOnly = genericTitle(contract);
    if (project != null && !includesProject(title, project.value())) {
      title = project.value() + title;
      if (title.length() > 200) {
        notices.add("项目名称与合同名称合计超过 200 字，请核对后填写。");
        return null;
      }
      if (verifiedTitle || typeOnly)
        evidence.add(new FieldEvidence("title", project.citation().source(), project.citation().text()));
    }
    if (verifiedTitle || typeOnly)
      evidence.add(new FieldEvidence("title", contract.citation().source(), contract.citation().text()));
    else notices.add("请对照原件核对识别出的合同名称。");
    return title;
  }

  private static List<DocumentName> namedFields(List<Line> lines, Pattern label) {
    var names = new LinkedHashMap<String, DocumentName>();
    for (int index = 0; index < lines.size(); index++) {
      Line line = lines.get(index);
      var match = label.matcher(line.text());
      if (!match.matches()) continue;
      String value = match.group(1).strip();
      if (value.isEmpty() && index + 1 < lines.size()) {
        Line next = lines.get(index + 1);
        if (line.source().endsWith("页") && !line.source().equals(next.source())) continue;
        value = next.text();
        if (value.length() > 200 || NAME_STOP.matcher(value).find() || HEADING.matcher(value).find()
            || CONTRACT_NAME.matcher(value).matches() || PROJECT_NAME.matcher(value).matches()) continue;
        line = new Line(line.text() + " " + value, line.source().equals(next.source()) ? line.source() : line.source() + "–" + next.source());
      }
      if (!value.isBlank()) names.putIfAbsent(ContractTimeline.normalized(value), new DocumentName(value, line));
    }
    return List.copyOf(names.values());
  }

  private static List<DocumentName> concreteTitles(List<DocumentName> names) {
    var titles = new LinkedHashMap<String, DocumentName>();
    for (var name : names) {
      String normalized = ContractTimeline.normalized(name.value());
      if (HEADER_TITLE.matcher(normalized).matches() && !genericTitle(name)) titles.putIfAbsent(normalized, name);
    }
    return List.copyOf(titles.values());
  }

  private static boolean genericTitle(DocumentName name) {
    return GENERIC_TITLE.matcher(ContractTimeline.normalized(name.value())).matches();
  }

  private static boolean includesProject(String title, String project) {
    String normalized = ContractTimeline.normalized(project);
    if (normalized.length() > 2 && normalized.endsWith("项目")) normalized = normalized.substring(0, normalized.length() - 2);
    return ContractTimeline.normalized(title).contains(normalized);
  }

  private static String single(LinkedHashSet<String> candidates, String label, List<String> notices) {
    if (candidates.size() > 1) notices.add("原件中出现多个候选" + label + "，请核对后填写。");
    return candidates.size() == 1 ? candidates.getFirst() : null;
  }

  record PdfReading(Map<Integer, String> pages, ExtractionProgress progress, List<String> notices,
      Map<Integer, mailuo.workbench.business.contracts.api.ContractIntake.OcrPage> ocrPages) {}

  PdfReading readPdf(Path file, List<Integer> retryPages, List<Integer> previousFailures,
      Consumer<ExtractionProgress> report) throws IOException {
    return readPdfWithProgress(file, retryPages,
        new ExtractionProgress("complete", 0, 0, 0, 0, List.of(), previousFailures), report);
  }

  PdfReading readPdfWithProgress(Path file, List<Integer> retryPages, ExtractionProgress previous,
      Consumer<ExtractionProgress> report) throws IOException {
    var textByPage = new TreeMap<Integer, String>();
    var geometry = new TreeMap<Integer, mailuo.workbench.business.contracts.api.ContractIntake.OcrPage>();
    var scanPages = new ArrayList<Integer>();
    var notices = new ArrayList<String>();
    var lowConfidence = new ArrayList<Integer>();
    try (var pdf = Loader.loadPDF(file.toFile())) {
      int pages = pdf.getNumberOfPages();
      if (retryPages != null && retryPages.stream().anyMatch(page -> page == null || page < 1 || page > pages))
        throw new IllegalArgumentException("原文页码超出合同范围");
      boolean retry = retryPages != null;
      var progress = new PageProgress(pages, previous, retry, report);
      if (retry) {
        scanPages.addAll(retryPages);
      } else {
        progress.send("reading");
        var reader = new PDFTextStripper();
        reader.setSortByPosition(true);
        for (int page = 1; page <= pages; page++) {
          var text = readTextLayer(reader, pdf, page);
          textByPage.put(page, text);
          long readable = readableChars(text);
          if (readable == 0 || readable < 24 && hasImage(pdf.getPage(page - 1).getResources(), new HashSet<>())) {
            scanPages.add(page);
          } else {
            progress.recognized++;
            if (complexTable(text)) progress.review.add(page);
          }
          if (page % 8 == 0 || page == pages) progress.send("reading");
        }
      }
      if (!scanPages.isEmpty() && ocr != null && ocr.available()) {
        var remaining = new HashSet<>(scanPages);
        int recognizedBefore = progress.recognized;
        ocr.scan(pdf, scanPages, retry, batch -> {
          progress.batch = batch;
          progress.send("ocr");
        }, (page, result) -> {
          remaining.remove(page);
          if (result != null) geometry.put(page, result.geometry());
          String text = result == null ? "" : String.join("\n", result.lines());
          if (result != null && result.blank() && readableChars(textByPage.getOrDefault(page, "")) == 0) {
            progress.markBlank(page, retry);
          } else if (readableChars(text) > readableChars(textByPage.getOrDefault(page, ""))) {
            textByPage.put(page, text);
            progress.markRecognized(page, retry);
            if (result.lowConfidence()) lowConfidence.add(page);
            if (SIGNATURE.matcher(text).find() || complexTable(text)
                || result.lowConfidence() && (page == 1 || RISKY_FACT.matcher(text).find())) progress.review.add(page);
          } else {
            progress.failed.add(page);
          }
          progress.send("ocr");
        });
        progress.failed.addAll(remaining);
        int recognized = progress.recognized - recognizedBefore;
        if (recognized > 0) {
          notices.add("已在工作站 OCR 识别 " + recognized + " 页，请对照原件核对合同编号、金额和日期。");
        }
      } else if (!scanPages.isEmpty()) {
        progress.failed.addAll(scanPages);
        if (ocr != null) notices.add("工作站尚未配置扫描件 OCR。");
      }
      if (!progress.failed.isEmpty()) notices.add("第 " + pageNumbers(List.copyOf(progress.failed)) + " 页未取得可用 OCR 文字，请核对原件。");
      if (!lowConfidence.isEmpty()) notices.add("第 " + pageNumbers(lowConfidence) + " 页含置信度较低的扫描文字，请核对原件。");
      return new PdfReading(textByPage, progress.snapshot("complete"), List.copyOf(notices), geometry);
    }
  }

  private static boolean complexTable(String text) {
    var columns = new HashSet<String>();
    var matches = TABLE_COLUMN.matcher(text);
    while (matches.find()) columns.add(matches.group());
    return columns.size() >= 4;
  }

  private static String readTextLayer(PDFTextStripper reader, PDDocument pdf, int page) {
    reader.setStartPage(page);
    reader.setEndPage(page);
    try {
      return reader.getText(pdf);
    } catch (IOException | RuntimeException failure) {
      return "";
    }
  }

  private static final class PageProgress {
    private final int total;
    private final Consumer<ExtractionProgress> report;
    private final Set<Integer> failed;
    private final Set<Integer> blank;
    private final Set<Integer> review;
    private final Set<Integer> reviewed;
    private int recognized;
    private ContractScanOcr.Batch batch = new ContractScanOcr.Batch(0, 0, List.of());

    private PageProgress(int total, ExtractionProgress previous, boolean retry, Consumer<ExtractionProgress> report) {
      this.total = total;
      this.report = report;
      this.failed = new TreeSet<>(previous.failedPages());
      this.blank = new TreeSet<>(previous.blankPages());
      this.review = new TreeSet<>(previous.reviewPages());
      this.reviewed = new TreeSet<>(previous.reviewedPages());
      this.recognized = !retry ? 0 : previous.totalPages() == 0 ? total - failed.size() : previous.recognizedPages();
    }

    private ExtractionProgress snapshot(String phase) {
      return new ExtractionProgress(phase, total, recognized, batch.number(), batch.total(), batch.pages(), List.copyOf(failed),
          List.copyOf(blank), List.copyOf(review), List.copyOf(reviewed));
    }

    private void markRecognized(int page, boolean retry) {
      boolean unread = failed.remove(page) | blank.remove(page);
      if (!retry || unread) recognized++;
    }

    private void markBlank(int page, boolean retry) {
      if (retry && !failed.contains(page) && !blank.contains(page)) recognized--;
      failed.remove(page);
      review.remove(page);
      blank.add(page);
    }

    private void send(String phase) {
      report.accept(snapshot(phase));
    }
  }

  private static String pageNumbers(List<Integer> pages) {
    return String.join("、", pages.stream().map(String::valueOf).toList());
  }

  private static long readableChars(String text) {
    return text.codePoints().filter(Character::isLetterOrDigit).count();
  }

  private static boolean hasImage(PDResources resources, Set<COSDictionary> seen) {
    if (resources == null || !seen.add(resources.getCOSObject())) return false;
    for (var name : resources.getXObjectNames()) {
      if (resources.isImageXObject(name)) return true;
      try {
        if (resources.getXObject(name) instanceof PDFormXObject form && hasImage(form.getResources(), seen)) return true;
      } catch (IOException invalidObject) {
        // A broken image resource should not suppress the existing text layer.
      }
    }
    return false;
  }

  private static List<Line> word(Path file) throws IOException, XMLStreamException {
    try (var zip = new ZipFile(file.toFile())) {
      var entry = zip.getEntry("word/document.xml");
      if (entry == null) return List.of();
      try (var source = zip.getInputStream(entry)) {
        var xml = source.readNBytes(MAX_XML_BYTES + 1);
        if (xml.length > MAX_XML_BYTES) throw new IOException();
        return paragraphs(xml);
      }
    }
  }

  private static List<Line> paragraphs(byte[] xml) throws XMLStreamException {
    var factory = XMLInputFactory.newFactory();
    factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
    factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
    var reader = factory.createXMLStreamReader(new ByteArrayInputStream(xml));
    var lines = new ArrayList<Line>();
    var paragraph = new StringBuilder();
    int index = 0;
    try {
      while (reader.hasNext()) {
        int event = reader.next();
        if (event == XMLStreamConstants.START_ELEMENT && "t".equals(reader.getLocalName()))
          paragraph.append(reader.getElementText());
        else if (event == XMLStreamConstants.END_ELEMENT && "p".equals(reader.getLocalName())) {
          index++;
          String line = clean(paragraph.toString());
          if (!line.isBlank()) lines.add(new Line(line, "第" + index + "段"));
          paragraph.setLength(0);
        }
      }
      return lines;
    } finally {
      reader.close();
    }
  }

  private static String text(Path file, List<String> notices) throws IOException {
    byte[] prefix;
    try (var source = Files.newInputStream(file)) {
      prefix = source.readNBytes(MAX_TEXT_BYTES + 1);
    }
    boolean partial = prefix.length > MAX_TEXT_BYTES;
    if (partial) notices.add("文字原件较长，已读取前部内容，请核对后续条款。原件会完整保存。");
    var input = ByteBuffer.wrap(prefix, 0, Math.min(prefix.length, MAX_TEXT_BYTES));
    try {
      return decode(input, StandardCharsets.UTF_8, partial);
    } catch (CharacterCodingException invalidUtf8) {
      return decode(input.rewind(), Charset.forName("GB18030"), partial);
    }
  }

  private static String decode(ByteBuffer input, Charset charset, boolean partial) throws CharacterCodingException {
    var decoder = charset.newDecoder();
    if (!partial) return decoder.decode(input).toString();
    var output = CharBuffer.allocate(input.remaining());
    var result = decoder.decode(input, output, false);
    if (result.isError()) result.throwException();
    return output.flip().toString();
  }

  private static List<Line> lines(String text, String format) {
    var lines = new ArrayList<Line>();
    var values = text.split("\\R");
    for (int i = 0; i < values.length; i++) {
      String line = clean(values[i]);
      if (!line.isBlank()) lines.add(new Line(line, format.formatted(i + 1)));
    }
    return lines;
  }

  private static List<Line> sections(List<Line> lines) {
    var result = new ArrayList<Line>();
    var text = new StringBuilder();
    String source = "";
    String heading = "";
    for (var line : lines) {
      var matcher = HEADING.matcher(line.text());
      boolean startsSection = matcher.find();
      if (startsSection || !line.source().equals(source) && (line.source().endsWith("页") || heading.isEmpty())) {
        if (!text.isEmpty()) result.add(new Line(text.toString(), source + heading));
        text.setLength(0);
        source = line.source();
        heading = startsSection ? " " + matcher.group() : "";
      }
      if (!text.isEmpty()) text.append('\n');
      text.append(line.text());
    }
    if (!text.isEmpty()) result.add(new Line(text.toString(), source + heading));
    return result;
  }

  private static void total(Line line, Map<String, Amount> amounts) {
    var labels = TOTAL.matcher(line.text());
    while (labels.find()) {
      String details = java.text.Normalizer.normalize(labels.group(1), java.text.Normalizer.Form.NFKC);
      var lower = SMALL_MONEY.matcher(details);
      var matcher = lower.find() ? lower : DIRECT_MONEY.matcher(details);
      if (matcher != lower && !matcher.lookingAt()) continue;
      String suffix = matcher.group(3);
      String prefix = matcher.group(1);
      String number = matcher.group(2).replace(",", "").replace("，", "");
      if (number.length() > 19 || prefix == null && suffix == null
          || details.substring(matcher.end()).stripLeading().startsWith("%")) continue;
      var amount = new java.math.BigDecimal(number);
      if ("万元".equals(suffix)) amount = amount.movePointRight(4);
      if ("亿元".equals(suffix)) amount = amount.movePointRight(8);
      String currency = switch (prefix == null ? suffix : prefix.toUpperCase(java.util.Locale.ROOT)) {
        case "美元", "USD" -> "USD";
        case "欧元", "EUR" -> "EUR";
        default -> "CNY";
      };
      var value = new Amount(amount.stripTrailingZeros().toPlainString(), currency, line.source(), clip(labels.group(), 360));
      amounts.putIfAbsent(value.number() + " " + currency, value);
    }
  }

  private static String clean(String value) {
    return value.replace('\u00a0', ' ').replace("\uFEFF", "").replace("\u0000", "").strip();
  }

  private static String join(List<Line> lines, int limit, int lineLimit) {
    return clip(String.join("\n", lines.stream().map(line -> clip(line.text(), lineLimit)).toList()), limit);
  }

  private static String clip(String value, int limit) {
    if (value.length() <= limit) return value;
    int end = Character.isHighSurrogate(value.charAt(limit - 1)) ? limit - 1 : limit;
    return value.substring(0, end).stripTrailing();
  }
}
