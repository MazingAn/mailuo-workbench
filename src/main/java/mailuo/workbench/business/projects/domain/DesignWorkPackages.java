package mailuo.workbench.business.projects.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.regex.Pattern;
import mailuo.workbench.business.projects.api.ProjectDesign.*;

/** 只取文档里写明的实施与验证段，不替经办人编造任务或通过标准。 */
public final class DesignWorkPackages {
  private DesignWorkPackages() {}
  private static final Pattern HEADING = Pattern.compile("^#{1,6}\\s+(.+)$");
  private static final Pattern PACKAGE = Pattern.compile("^(?:交付项|工作包|研发任务|任务)\\s*[：:]\\s*(.*)$");
  private static final Pattern PARENT = Pattern.compile("^父任务编号\\s*[：:]\\s*(.*)$");
  private static final Pattern PROJECT_TASK_ID = Pattern.compile("project-work:[0-9a-f]{64}");
  private static final Pattern FIELD = Pattern.compile(
      "^(实施步骤|实施指导|实施|步骤|指导|实现|操作|验证方法|验证|验收标准|验收条件|验收|完成标准|检查标准|预期结果)(?:\\s*[：:]\\s*(.*)|\\s*)$");
  private static final Set<String> STEPS = Set.of("实施步骤","实施指导","实施","步骤","指导","实现","操作");
  private static final Pattern CONTEXT = Pattern.compile("^(?:背景|项目背景|目标|范围|约束|说明|前言|项目概述)(?:$|[与和、及：:].*)");
  private static final Pattern PLACEHOLDER = Pattern.compile("^(?:待填(?:写)?|待补(?:充)?|请填写.*|待定|TBD|TODO|名称|具体怎么做|怎么核查|可核查的结果|通过条件|[.。…_\\-]+|[【〈<\\[].+[】〉>\\]])$", Pattern.CASE_INSENSITIVE);
  public static Suggestions read(Document doc, Map<String,String> confirmed) {
    var items = new ArrayList<Proposal>();
    var issues = new ArrayList<String>();
    var counts = new HashMap<String,Integer>();
    Block block = null;
    String fence = null;
    boolean simulation = false;
    for (var line : doc.body().split("\\R",-1)) {
      var clean = line.strip().replace("**","");
      if (simulation) {
        if (clean.equals("<!-- /mailuo:workflow-simulation -->")) simulation = false;
        continue;
      }
      if (fence != null) {
        if (block != null) block.add(line);
        if (clean.startsWith(fence)) fence = null;
        continue;
      }
      if (clean.equals("<!-- mailuo:workflow-simulation -->")) {
        if (block != null) block.finish(counts, confirmed, items, issues);
        block = null;
        simulation = true;
        continue;
      }
      if (clean.startsWith("\u0060\u0060\u0060") || clean.startsWith("~~~")) {
        fence = clean.substring(0,3);
        if (block != null) block.add(line);
        continue;
      }
      var heading = HEADING.matcher(clean);
      boolean markdown = heading.matches();
      var label = markdown ? heading.group(1).strip() : clean;
      var parent = PARENT.matcher(clean);
      if (block != null && parent.matches()) {
        var id = parent.group(1).strip();
        if (block.active != null || block.parentTaskId != null || !validParentId(id)) block.invalidParent = true;
        block.parentTaskId = id;
        block.raw.add(line);
        continue;
      }
      var field = FIELD.matcher(label.replaceFirst("^[-*]\\s+",""));
      if (field.matches() && block != null) {
        block.raw.add(line);
        block.active = STEPS.contains(field.group(1)) ? block.steps : block.checks;
        if (field.group(2) != null && !field.group(2).isBlank()) block.active.add(field.group(2));
        continue;
      }
      var explicit = PACKAGE.matcher(label);
      boolean named = explicit.matches();
      if (markdown || named) {
        if (block != null) block.finish(counts, confirmed, items, issues);
        var title = named ? explicit.group(1).strip() : label;
        block = !named && CONTEXT.matcher(title).find() ? null : new Block(title, named, line);
      } else if (block != null) {
        block.add(line);
      }
    }
    if (block != null) block.finish(counts, confirmed, items, issues);
    return new Suggestions(doc.version(), "DOCUMENT_RULES", List.copyOf(items), List.copyOf(issues));
  }
  public static boolean concrete(String value) {
    if (value == null || value.isBlank()) return false;
    return !PLACEHOLDER.matcher(value.strip()).matches();
  }
  public static boolean validParentId(String id) {
    return id != null && PROJECT_TASK_ID.matcher(id).matches();
  }

  /** 只认交付项开头的需求依据区；实施说明、代码示例和引用中的同名字段不构成父子关系。 */
  public static boolean quotesParentSource(Proposal child, String parentSource) {
    var lines = child.sourceText().lines().skip(1).toList();
    int at = 0;
    while (at < lines.size()) {
      var header = lines.get(at++).strip();
      if (header.isBlank() || PARENT.matcher(header).matches() || header.startsWith("仿真边界：")) continue;
      if (!header.equals("需求依据")) return false;
      var quote = new ArrayList<String>();
      while (at < lines.size()) {
        var line = lines.get(at++);
        if (line.equals(">")) quote.add("");
        else if (line.startsWith("> ")) quote.add(line.substring(2));
        else break;
      }
      return !quote.isEmpty() && String.join("\n", quote).equals(parentSource.replace("\r\n","\n"));
    }
    return false;
  }
  private static String key(String value) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
  }
  private static final class Block {
    final String title;
    final boolean named;
    final List<String> raw = new ArrayList<>(), steps = new ArrayList<>(), checks = new ArrayList<>();
    List<String> active;
    String parentTaskId;
    boolean invalidParent;
    Block(String title, boolean named, String heading) {
      this.title=title; this.named=named; raw.add(heading);
    }
    void add(String line) {
      raw.add(line);
      if (active != null) active.add(line);
    }
    void finish(Map<String,Integer> counts, Map<String,String> confirmed, List<Proposal> items, List<String> issues) {
      if (!named && (steps.isEmpty() || checks.isEmpty())) return;
      var guidance = String.join("\n",steps).strip();
      var criterion = String.join("\n",checks).strip();
      var source = String.join("\n",raw).strip();
      String normalized = title.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").strip();
      int sequence = counts.merge(normalized,1,Integer::sum);
      if (invalidParent) {
        issues.add("“" + title + "”的父任务编号须在实施步骤前单独填写一次，请从已确认任务重新带入。");
        return;
      }
      if (!concrete(title) || !concrete(guidance) || !concrete(criterion)) {
        issues.add("“" + (title.isBlank() ? "未命名交付项" : title) + "”需要填写实际的名称、实施步骤和验证标准。");
        return;
      }
      if (title.length()>160 || guidance.length()>3000 || criterion.length()>3000 || source.length()>10000) {
        issues.add("“" + title.substring(0,Math.min(160,title.length())) + "”超过单项长度，请拆成较小的交付项。");
        return;
      }
      String sourceKey = key(normalized + "\n" + sequence);
      items.add(new Proposal(sourceKey,title,source,title,guidance,criterion,confirmed.get(sourceKey),parentTaskId));
    }
  }
}
