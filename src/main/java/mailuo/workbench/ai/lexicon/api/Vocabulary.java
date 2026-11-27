package mailuo.workbench.ai.lexicon.api;

import java.time.Instant;
import java.util.List;

/** 语音和会议共用的只读词汇投影，不包含客户联系资料、业务写入口或模型指令。 */
public final class Vocabulary {
  private Vocabulary() {}
  public enum Kind { EMPLOYEE, CUSTOMER_PERSON, CUSTOMER_COMPANY, INDUSTRY }
  public record Term(String id, String text, List<String> aliases, List<String> pronunciations,
      Kind kind, String source, String entityId, String organizationId, long version) {
    public Term {
      if (id == null || !id.matches("[a-zA-Z0-9:_-]{1,200}") || text == null || text.isBlank()
          || text.length() > 200 || kind == null || source == null || source.isBlank() || version < 0)
        throw new IllegalArgumentException("词条编号、名称、来源或版本无效");
      text = text.replaceAll("[\\p{Cntrl}\\s]+", " ").strip();
      if(text.isBlank())throw new IllegalArgumentException("词条名称无效");
      aliases = clean(aliases, 30, 200);
      pronunciations = clean(pronunciations, 12, 300);
      if(pronunciations.stream().anyMatch(value->!value.matches("[A-Za-züÜ ']+")))
        throw new IllegalArgumentException("读音请使用不带声调的拼音，可用空格分隔");
    }
    private static List<String> clean(List<String> values, int max, int length) {
      if (values == null) return List.of();
      if (values.size() > max || values.stream().anyMatch(s -> s == null || s.isBlank() || s.length() > length))
        throw new IllegalArgumentException("别称或读音无效");
      var cleaned=values.stream().map(value->value.replaceAll("[\\p{Cntrl}\\s]+", " ").strip()).distinct().toList();
      if(cleaned.stream().anyMatch(String::isBlank))throw new IllegalArgumentException("别称或读音无效");
      return cleaned;
    }
  }
  public record Sync(String cursor, boolean reset, String authorizationVersion, Instant leaseExpiresAt,
      List<Term> upserts, List<String> deletions) {
    public Sync { upserts = List.copyOf(upserts); deletions = List.copyOf(deletions); }
  }
  /** 编辑不立即替换已发布版；发布和停用均使用乐观版本。 */
  public record Entry(Term draft, Term published, long version) {}
}
