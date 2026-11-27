package mailuo.workbench.business.contracts.application;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import mailuo.workbench.business.contracts.api.ContractIntake.TextBatch;

/** Extracts both signatories from labeled names in the original. */
final class ContractPartyNames {
  private static final Pattern MARKER = Pattern.compile("^\\[[^\\]]+]\\s*");
  private static final Pattern PEER = Pattern.compile("[甲乙]\\h*方(?:\\h*[（(][^）)]{1,24}[）)])?(?:\\h*(?:单位)?名称)?\\s*[:：]");
  private static final Pattern SEAL = Pattern.compile("[（(](?:签字|签章|盖章)[）)]");
  private static final Pattern PARTY_A = Pattern.compile(
      "^(?:合同)?(?:甲\\h*方|采购人|采购单位|采购方|委托方|买方|需方|发包人)"
          + "(?:\\h*[（(][^）)]{1,24}[）)])?(?:\\h*(?:单位)?名称)?(?:\\h*[:：]\\h*|\\h+|$)(.*)$");
  private static final Pattern PARTY_B = Pattern.compile(
      "^(?:合同)?(?:乙\\h*方|供应商|供应方|销售方|受托方|卖方|供方|承包人)"
          + "(?:\\h*[（(][^）)]{1,24}[）)])?(?:\\h*(?:单位)?名称)?(?:\\h*[:：]\\h*|\\h+|$)(.*)$");
  private static final Pattern FIELD = Pattern.compile("[；;]|\\h*(?=(?:[甲乙]\\s*方|地址|法定代表人|联系人|统一社会信用代码)\\s*[:：])");
  private static final Pattern OTHER_FIELD = Pattern.compile("^(?:[甲乙]\\s*方|地址|法定代表人|签字|签章|盖章|电话|联系人|统一社会信用代码|合同编号|合同名称|签订日期|单位名称)");
  private static final Pattern SIDE_HEADING = Pattern.compile("^.{0,12}[（(][甲乙]\\h*方[）)]$");

  private ContractPartyNames() {}

  static List<String> extract(List<TextBatch> batches) { return extract(batches, PARTY_A); }
  static List<String> extractPartyB(List<TextBatch> batches) { return extract(batches, PARTY_B); }

  private static List<String> extract(List<TextBatch> batches, Pattern label) {
    var explicit = new LinkedHashMap<String, String>();
    var fallback = new LinkedHashMap<String, String>();
    for (var batch : batches) {
      boolean awaitingName = false;
      String previousLocation = "";
      for (var raw : batch.text().lines().toList()) {
        var marker = MARKER.matcher(raw.strip());
        String location = marker.find() ? marker.group() : "";
        var line = MARKER.matcher(raw.strip()).replaceFirst("");
        if (!previousLocation.equals(location) && previousLocation.contains("页")) awaitingName = false;
        previousLocation = location;
        var peers = PEER.matcher(line);
        while (peers.find()) {
          var match = label.matcher(line.substring(peers.start()));
          if (match.matches()) add(explicit, match.group(1));
        }
        var party = label.matcher(line);
        if (party.matches()) {
          var name = party.group(1).strip();
          awaitingName = name.isBlank();
          if (!awaitingName && !PEER.matcher(line).lookingAt()) add(fallback, name);
        } else if (awaitingName && !line.isBlank()) {
          add(explicit, line);
          awaitingName = false;
        }
      }
    }
    return (explicit.isEmpty() ? fallback : explicit).values().stream().limit(12).toList();
  }

  private static void add(Map<String, String> result, String raw) {
    var name = FIELD.split(raw, 2)[0].strip().replaceAll("[。；;]+$", "");
    var seal = SEAL.matcher(name);
    if (seal.find()) {
      if (!name.substring(seal.end()).isBlank()) return;
      name = name.substring(0, seal.start()).stripTrailing();
    }
    if (name.length() >= 2 && name.length() <= 200 && !OTHER_FIELD.matcher(name).find() && !SIDE_HEADING.matcher(name).matches()
        && !name.matches("^(?:应当|应于|应在|负责|有权|不得|按照|需要|同意).*")
        && !name.matches(".*[，,。；;：:].*")) result.putIfAbsent(ContractTimeline.normalized(name), name);
  }
}
