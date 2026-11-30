package mailuo.workbench.business.knowledge.api;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.time.Instant;
import java.util.List;

/** 一个项目对应一个稳定知识空间，资料内容与检索索引通过后续用例接入。 */
public final class KnowledgeFile {
  private KnowledgeFile() {}
  public record Section(String code, String name, String guidance) {}
  public record Space(String id, String projectId, String templateId, int templateVersion,
                      long version, List<Section> sections, String initializedBy, Instant initializedAt) {
    public Space { sections = List.copyOf(sections); }
  }
  public record Layout(long version, List<Section> sections) {}
  public record ArchiveTarget(String id, String name) {}
  public record SourceContract(String id, String number, String title) {}
  public record Opened(@JsonUnwrapped Space space, boolean canUpload, SourceContract sourceContract) {}
}
