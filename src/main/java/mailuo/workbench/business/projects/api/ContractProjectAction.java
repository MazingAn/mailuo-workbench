package mailuo.workbench.business.projects.api;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import java.util.List;

/** 从合同核对项目时可见的选项和明确确认后的回执。 */
public final class ContractProjectAction {
  private ContractProjectAction() {}
  public enum Mode { LINK, CREATE }
  public record Choice(Mode mode, Long contractRevision, String projectId, Long projectVersion,
                       String projectName, String organizationId, boolean confirmed) {
    public Choice {
      if (!confirmed || mode == null || contractRevision == null || contractRevision < 0)
        throw new IllegalArgumentException("请核对合同版本并明确确认");
      if (mode == Mode.LINK) {
        if (projectId == null || projectId.isBlank() || projectVersion == null || projectVersion < 1 ||
            projectName != null || organizationId != null)
          throw new IllegalArgumentException("请选择已有候选项目并核对版本");
      } else {
        if (projectId != null || projectVersion != null || projectName == null || projectName.isBlank() ||
            projectName.length() > 200 || organizationId == null || organizationId.isBlank())
          throw new IllegalArgumentException("请填写项目名称并选择归属部门");
        projectName = projectName.strip();
      }
    }
    @JsonAnySetter public void unknown(String field, Object ignored) {
      throw new IllegalArgumentException("包含项目确认不支持的字段");
    }
  }
  public record Candidate(String projectId, String projectName, long projectVersion, String organizationName,
                          String ownerName, List<String> reasons, boolean alreadyLinked, boolean canManage) {}
  public record Organization(String id, String name) {}
  public record Receipt(String contractId, String projectId, String projectName, Mode mode) {}
  public record Options(String contractId, String contractTitle, String contractNumber, long contractRevision,
                        List<Candidate> candidates, List<Organization> organizations, String suggestedName,
                        String customerName, String ownerName, String templateName, Receipt receipt) {}
}
