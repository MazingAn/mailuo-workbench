package mailuo.workbench.business.contracts.application;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

public final class ContractReadingSkill {
  static final String EXTRACT = prompt("SKILL.md");
  static final String DESKTOP = EXTRACT + """

      桌面合同录入另在同一个 JSON 对象中返回 workItems 数组，最多三项。
      优先读附件中的技术协议和交付清单，摘取具体功能、软件、设备、文档或服务。
      每项使用 {"text":"原文里的短条目","source":"第12页","quote":"同页包含该条目的连续原文"}。
      text 必须逐字出现在 quote 中。没有可定位的具体工作就留空。
      """;
  public static final String TRANSCRIBE_PAGE = prompt("visual-review.md");

  private ContractReadingSkill() {}

  public static JsonNode readReply(JsonMapper json, String response) {
    return json.readTree(response.strip().replaceFirst("^\\x60{3}(?:json)?\\s*", "").replaceFirst("\\s*\\x60{3}$", ""));
  }

  private static String prompt(String filename) {
    try (var stream = ContractReadingSkill.class.getResourceAsStream("/contracts/skills/contract-reading/" + filename)) {
      if (stream == null) throw new IllegalStateException("缺少合同阅读 Skill 提示词");
      return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException failure) {
      throw new UncheckedIOException("无法加载合同阅读 Skill 提示词", failure);
    }
  }
}
