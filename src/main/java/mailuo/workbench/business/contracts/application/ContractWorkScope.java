package mailuo.workbench.business.contracts.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.regex.Pattern;
import mailuo.workbench.business.contracts.api.ContractIntake.FieldEvidence;
import mailuo.workbench.business.contracts.application.ContractIntakeFacts.SourceLine;

/** Reads the technical and delivery schedules before falling back to explicit obligations in the main text. */
final class ContractWorkScope {
  private static final Pattern ATTACHMENT = Pattern.compile("^附件[一二三四五六七八九十0-9]+(?:[:：、.．\\s].{0,45}|)$");
  private static final Pattern TECHNICAL = Pattern.compile("^《?(?:项目)?(?:技术协议|技术规格书|技术需求书|需求规格说明书)》?$");
  private static final Pattern DELIVERY = Pattern.compile("^《?[^。，；：:]{0,18}(?:交付清单|交货清单|交付物清单)》?$");
  private static final Pattern FUNCTION_START = Pattern.compile("^[（(]?[0-9一二三四五六七八九]+(?:[）).、])?\\s*(?:功能要求|功能需求)$");
  private static final Pattern FUNCTION_END = Pattern.compile("^[（(]?[0-9一二三四五六七八九]+(?:[）).、])?\\s*(?:技术要求|服务要求|性能要求|非功能要求)$");
  private static final Pattern ROW_INDEX = Pattern.compile("^[0-9]{1,2}$");
  private static final Pattern MODULE = Pattern.compile("^(?:[0-9]{1,2}(?![.、]))?"
      + "([\\p{IsHan}A-Za-z][\\p{IsHan}A-Za-z0-9]{0,19}?(?:管理|解析|复现|识别|评估|档案|学习|练习|分析|查询|统计|登记|审批|配置|模块|功能))");
  private static final Pattern COMPONENT = Pattern.compile("服务器端|服务端|桌面客户端|移动客户端|客户端|网页端|Web端|移动端|仿真程序");
  private static final Pattern MATERIAL = Pattern.compile("源代码|用户手册|二次开发手册|部署手册|操作手册|测试报告|接口文档|技术文档|安装包");
  private static final Pattern RESOURCE = Pattern.compile("教学样片|培训视频|教学视频|课程视频|培训教材|教学课件|课件|样机");
  private static final Pattern QUANTITY = Pattern.compile("^\\h*(?:(\\d{1,5})\\h*([个套份册件])|([个套份册件])\\h*(\\d{1,5}))(?:\\h*$|[，。；])");
  private static final Pattern EQUIPMENT = Pattern.compile("服务器|客户端计算机|工作站|交换机|UPS(?:电源)?");
  private static final Pattern HARDWARE_UNIT = Pattern.compile("^(?:\\d{1,5}台|台\\d{0,5})$");
  private static final Pattern SUBSTANTIVE = Pattern.compile("^(?:(?:乙方|供应方|受托方|承包方)(?:应当|应|须|负责)?)?"
      + "(?:开发|建设|制作|设计|提供|交付|采购|安装|集成|实施)(?=.{5,})");
  private static final Pattern ITEM_PREFIX = Pattern.compile("^\\s*(?:[（(][0-9一二三四五六七八九]+[)）]|[0-9一二三四五六七八九]+[.、)）])\\s*");
  private static final Pattern SUBHEADING = Pattern.compile("^[（(]?[0-9一二三四五六七八九]+[）).、]\\s*(功能(?:要求|需求)|技术要求|性能要求|服务要求)$");
  private static final Pattern SPECIFICATION = Pattern.compile("使用|支持|采用|兼容|不少于|不低于|并发|分辨率|格式|程序|操作系统");

  record Result(String summary, String article, String articleSource) {}

  private ContractWorkScope() {}

  static boolean attachmentHeading(String text) { return ATTACHMENT.matcher(text).matches(); }

  static Result summarize(List<SourceLine> source, List<FieldEvidence> evidence) {
    var technical = new ArrayList<SourceLine>();
    var delivery = new ArrayList<SourceLine>();
    List<SourceLine> section = null;
    for (var line : source) {
      String heading = ContractTimeline.normalized(line.text());
      if (attachmentHeading(heading)) {
        section = null;
        heading = heading.replaceFirst("^附件[一二三四五六七八九十0-9]+[:：、.．]?", "");
      }
      if (TECHNICAL.matcher(heading).matches()) section = technical;
      else if (DELIVERY.matcher(heading).matches()) section = delivery;
      else if (section != null) section.add(line);
    }

    var items = new ArrayList<String>(3);
    var modules = modules(technical);
    if (!modules.isEmpty()) {
      items.add("开发" + String.join("、", modules.keySet()) + "等功能。");
      modules.values().stream().distinct().forEach(line -> cite(evidence, line));
    } else {
      addExplicit(technical, items, evidence, 1);
    }

    var components = terms(delivery, COMPONENT);
    var materials = terms(delivery, MATERIAL);
    if (!components.isEmpty() || !materials.isEmpty()) {
      var deliverables = new ArrayList<String>(components.keySet());
      deliverables.addAll(materials.keySet());
      items.add("交付" + String.join("、", deliverables) + "。");
      components.values().stream().distinct().forEach(line -> cite(evidence, line));
      materials.values().stream().distinct().forEach(line -> cite(evidence, line));
    }

    String supporting = supportingDeliverables(delivery, technical, evidence);
    if (supporting != null) items.add(supporting);
    addExplicit(delivery, items, evidence, 3);
    addExplicit(technical, items, evidence, 3);
    if (items.isEmpty()) addExplicit(source, items, evidence, 3);
    for (int index = 0; index < items.size(); index++) items.set(index, (index + 1) + "、" + items.get(index));

    var article = new ArrayList<String>();
    var articleSources = new java.util.LinkedHashSet<String>();
    addSection(article, articleSources, "功能要求", modules.entrySet().stream()
        .map(entry -> new SourceLine(entry.getValue().source(), entry.getKey())).toList());
    addSection(article, articleSources, "技术要求", requirements(technical, false));
    addSection(article, articleSources, "服务与部署", requirements(technical, true));
    var deliveryItems = new ArrayList<SourceLine>();
    components.forEach((term, line) -> deliveryItems.add(new SourceLine(line.source(), term)));
    materials.forEach((term, line) -> deliveryItems.add(new SourceLine(line.source(), term)));
    if (supporting != null && !delivery.isEmpty()) deliveryItems.add(new SourceLine(delivery.getFirst().source(), supporting));
    addSection(article, articleSources, "交付清单", deliveryItems);
    return new Result(items.isEmpty() ? null : String.join("\n", items),
        article.isEmpty() ? null : String.join("\n", article),
        articleSources.isEmpty() ? null : String.join("、", articleSources.stream().limit(16).toList()));
  }

  private static void addSection(List<String> article, java.util.Set<String> sources, String title, List<SourceLine> rows) {
    if (rows.isEmpty()) return;
    var pages = rows.stream().map(SourceLine::source).distinct().limit(8).toList();
    sources.addAll(pages);
    article.add("## " + title + " 【" + String.join("、", pages) + "】");
    rows.stream().map(row -> "- " + row.text()).forEach(article::add);
    article.add("");
  }

  private static List<SourceLine> requirements(List<SourceLine> technical, boolean service) {
    var rows = new LinkedHashMap<String, SourceLine>();
    String section = "";
    for (int index = 0; index < technical.size() && rows.size() < 8; index++) {
      var line = technical.get(index);
      var heading = SUBHEADING.matcher(ContractTimeline.normalized(line.text()));
      if (heading.matches()) {
        section = heading.group(1);
        continue;
      }
      if (service ? !section.equals("服务要求") : !section.matches("技术要求|性能要求")) continue;
      var item = ITEM_PREFIX.matcher(line.text());
      boolean numbered = item.find();
      if (service && !numbered) continue;
      String text = (numbered ? item.replaceFirst("") : line.text()).strip();
      if (text.length() < 7 || !service && !SPECIFICATION.matcher(text).find()) continue;
      if (service) {
        while (!text.matches(".*[。；;！!]$") && index + 1 < technical.size()) {
          var next = technical.get(index + 1);
          if (!next.source().equals(line.source()) || next.text().length() < 8 || ITEM_PREFIX.matcher(next.text()).find()
              || SUBHEADING.matcher(ContractTimeline.normalized(next.text())).matches() || text.length() + next.text().length() > 240) break;
          text += next.text();
          index++;
        }
      }
      if (text.length() <= 240) rows.putIfAbsent(ContractTimeline.normalized(text), new SourceLine(line.source(), text));
    }
    return List.copyOf(rows.values());
  }

  private static LinkedHashMap<String, SourceLine> modules(List<SourceLine> lines) {
    var names = new LinkedHashMap<String, SourceLine>();
    boolean inTable = false;
    for (int index = 0; index < lines.size(); index++) {
      var line = lines.get(index);
      String text = ContractTimeline.normalized(line.text());
      if (FUNCTION_START.matcher(text).matches()) inTable = true;
      if (FUNCTION_END.matcher(text).matches()) inTable = false;
      if (!inTable) continue;
      var name = MODULE.matcher(text);
      if (!name.find()) continue;
      boolean numbered = Character.isDigit(text.charAt(0)) || adjacentIndex(lines, index - 1) || adjacentIndex(lines, index + 1);
      if ((numbered || name.end() == text.length()) && !name.group(1).matches(
          "^(?:提供|支持|完成|可以|实现|根据|进行|包括|具有|满足).*|.*(?:的|所有).*"))
        names.putIfAbsent(name.group(1), line);
      if (names.size() == 9) break;
    }
    return names;
  }

  private static boolean adjacentIndex(List<SourceLine> lines, int index) {
    return index >= 0 && index < lines.size() && ROW_INDEX.matcher(lines.get(index).text().strip()).matches();
  }

  private static LinkedHashMap<String, SourceLine> terms(List<SourceLine> lines, Pattern pattern) {
    var terms = new LinkedHashMap<String, SourceLine>();
    for (var line : lines) {
      var match = pattern.matcher(line.text());
      while (match.find()) terms.putIfAbsent(match.group(), line);
    }
    return terms;
  }

  private static String supportingDeliverables(List<SourceLine> delivery, List<SourceLine> technical, List<FieldEvidence> evidence) {
    if (delivery.isEmpty()) return null;
    var extras = new LinkedHashMap<String, SourceLine>();
    for (int index = 0; index < delivery.size(); index++) {
      var line = delivery.get(index);
      var item = RESOURCE.matcher(line.text());
      if (!item.find()) continue;
      String tail = line.text().substring(item.end());
      if (index + 1 < delivery.size() && delivery.get(index + 1).source().equals(line.source()))
        tail = tail + " " + delivery.get(index + 1).text();
      var count = QUANTITY.matcher(tail);
      String prefix = count.find() ? (count.group(1) == null ? count.group(4) + count.group(3) : count.group(1) + count.group(2)) : "";
      extras.putIfAbsent(prefix + item.group(), line);
    }
    boolean hardware = delivery.stream().anyMatch(line -> HARDWARE_UNIT.matcher(ContractTimeline.normalized(line.text())).matches());
    var equipment = hardware ? terms(technical, EQUIPMENT) : new LinkedHashMap<String, SourceLine>();
    terms(delivery, EQUIPMENT).forEach(equipment::putIfAbsent);
    if (equipment.containsKey("UPS电源")) equipment.remove("UPS");
    if (extras.isEmpty() && !hardware && equipment.isEmpty()) return null;
    extras.values().forEach(line -> cite(evidence, line));
    equipment.values().stream().distinct().forEach(line -> cite(evidence, line));
    var pieces = new ArrayList<String>(extras.keySet());
    if (!equipment.isEmpty()) pieces.add(String.join("、", equipment.keySet()) + "等配套设备");
    else if (hardware) pieces.add("清单中的配套设备");
    return "交付" + String.join("，以及", pieces) + "。";
  }

  private static void addExplicit(List<SourceLine> lines, List<String> items, List<FieldEvidence> evidence, int limit) {
    for (var line : lines) {
      if (items.size() >= limit) return;
      String wording = ITEM_PREFIX.matcher(line.text()).replaceFirst("").split("[。；;]", 2)[0];
      if (wording.length() > 120 || !SUBSTANTIVE.matcher(wording).find()
          || wording.matches(".*(?:付款|返还|赔偿|违约|验收后|保修期|质保期|详见附件).*")) continue;
      String work = wording.replaceAll("[，,：:]+$", "") + "。";
      if (items.contains(work)) continue;
      items.add(work);
      cite(evidence, line);
    }
  }

  private static void cite(List<FieldEvidence> evidence, SourceLine line) {
    var source = new FieldEvidence("主要事项", line.source(), line.text());
    if (!evidence.contains(source)) evidence.add(source);
  }
}
