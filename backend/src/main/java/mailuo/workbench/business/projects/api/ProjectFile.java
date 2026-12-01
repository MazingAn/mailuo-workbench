package mailuo.workbench.business.projects.api;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** 项目模板与项目档案的公开契约。模板和字段定义随项目固定版本。 */
public final class ProjectFile {
  private ProjectFile() {}
  public enum Kind { TEXT, TEXTAREA, DATE, DECIMAL, SELECT }
  public enum Status { DRAFT, ACTIVE, ARCHIVED }
  public record Field(String code, String label, String group, Kind kind, boolean required,
                      String guidance, List<String> options) {
    public Field { options = options == null ? List.of() : List.copyOf(options); }
  }
  public record Section(String code, String name, String guidance) {}
  public record Template(String id, int version, String name, String description, List<Field> fields,
                         List<String> phases, List<Section> knowledgeSections) {
    public Template {
      fields = List.copyOf(fields);
      phases = List.copyOf(phases);
      knowledgeSections = List.copyOf(knowledgeSections);
    }
  }
  public record Input(long version, String name, String organizationId, String ownerId, String customerId,
                      String templateId, int templateVersion, Status status, Map<String, String> values,
                      Map<String, Boolean> required, List<Field> customFields) {
    public Input {
      try {
        values = values == null ? Map.of() : Map.copyOf(values);
        required = required == null ? Map.of() : Map.copyOf(required);
        customFields = customFields == null ? List.of() : List.copyOf(customFields);
      } catch (NullPointerException invalid) {
        throw new IllegalArgumentException("项目字段编码、内容和必填设置不能为 null");
      }
    }
  }
  public record ContractLink(String contractId, long revision, String role, String note,
                             String confirmedBy, Instant confirmedAt) {}
  public record Project(String id, long version, Input information, Template template,
                        List<ContractLink> contracts, String createdBy, Instant createdAt, Instant updatedAt) {
    public Project { contracts = List.copyOf(contracts); }
  }
  public record Summary(String id, long version, String name, String organizationId, String ownerId,
                        String templateId, Status status, Instant updatedAt) {}
  public record ContractSummary(String id, String number, String title, long revision, String amount, String currency,
      String amountSource, String signedOn, String fulfillmentStatus, String subject, String deliveryCycle,
      String technicalExcerpt, String technicalSource, String filename, boolean canViewDraft, boolean canFollowUp) {}
  public record View(Project project, List<String> missingRequired, List<ContractSummary> contractSummaries,
      String ownerName) {}
  public record Page(List<Summary> items, int nextOffset, boolean hasMore) {}
  public record CandidatePage(List<Candidate> items, int nextOffset, boolean hasMore) {}
  public record Candidate(String contractId, String number, String title, String customerId,
                          long revision, int score, List<String> reasons) {}
  public record Confirm(long version, long contractRevision, String role, String note, boolean confirmed) {}
  public record OrganizationOption(String id, String name, boolean canManage, boolean canArchiveIntake) {}
  public record PersonOption(String id, String name) {}
  public record Context(List<OrganizationOption> organizations) {}
}
