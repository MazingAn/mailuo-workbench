package mailuo.workbench.ai.transcription.domain;

import java.util.List;

public record VoiceConfiguration(String speaker, long version) {
  public record Option(String id, String label, String description) {}
  public static final String INSTRUCTION = "用自然清晰的普通话朗读，语速稍快，语气干练，句尾利落。";
  public static final List<Option> OPTIONS = List.of(
      new Option("vivian", "Vivian · 明亮女声", "清晰、明亮的普通话女声"),
      new Option("serena", "Serena · 温和女声", "温和、自然的普通话女声"),
      new Option("uncle_fu", "Uncle Fu · 稳重男声", "低沉、稳重的普通话男声"),
      new Option("dylan", "Dylan · 清朗男声", "清朗、自然，带北京口音"),
      new Option("eric", "Eric · 活力男声", "明亮、略沙哑，带四川口音"));
  public VoiceConfiguration {
    if (version < 1 || OPTIONS.stream().noneMatch(option -> option.id().equals(speaker)))
      throw new IllegalArgumentException("请选择当前引擎支持的公司音色");
  }
  public String label() { return OPTIONS.stream().filter(option -> option.id().equals(speaker)).findFirst().orElseThrow().label(); }
  public String profileId() { return "qwen3-" + speaker + "-workplace-v" + version; }
}
