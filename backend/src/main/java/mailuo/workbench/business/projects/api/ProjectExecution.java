package mailuo.workbench.business.projects.api;
import java.time.Instant;
import java.util.List;
import java.util.Map;
public final class ProjectExecution {
  private ProjectExecution() {}
  public enum StepState { TODO, IN_PROGRESS, BLOCKED, DONE, SKIPPED }
  public record Step(String id, String title, String guidance, StepState state, String ownerId,
      String plannedOn, String completedOn, String evidence, String note, Integer progressPercent) {
    public Step(String id, String title, String guidance, StepState state, String ownerId,
                String plannedOn, String completedOn, String evidence, String note) {
      this(id, title, guidance, state, ownerId, plannedOn, completedOn, evidence, note, null);
    }
    public Step {
      if (state == StepState.TODO || state == StepState.DONE) {
        progressPercent = state == StepState.TODO ? 0 : 100;
      } else if (state == StepState.SKIPPED) {
        progressPercent = null;
      } else if (progressPercent != null && (progressPercent < 0 || progressPercent >= 100)) {
        throw new IllegalArgumentException("进行中或阻塞的阶段进度须为 0 至 99");
      }
    }
  }
  public record Plan(String projectId, long version, boolean historical, List<Step> steps, String updatedBy, Instant updatedAt,
                     Instant lastActivityAt) {
    public Plan(String projectId, long version, boolean historical, List<Step> steps, String updatedBy, Instant updatedAt) {
      this(projectId, version, historical, steps, updatedBy, updatedAt, null);
    }
    public Plan { steps = List.copyOf(steps); }
  }
  public record Change(long version, boolean historical, List<Step> steps) {}
  public record AppendNote(String requestId, Long version, String note) {}
  public record NoteReceipt(String requestId, String projectId, String stepId, String stageTitle, long version) {}
  public record Guide(String goal, List<String> actions, String contact, String evidence, String example, String completion) {
    public Guide { actions = List.copyOf(actions); }
  }
  public record View(Plan plan, String state, int progress, String nextStepId, boolean canManage, Map<String, Guide> phaseGuides) {}
  public record LinkedProgress(String projectId, String name, ProjectFile.Status projectStatus, String state,
      int progress, String currentStage) {}
  public record ReportedPercent(String fieldLabel, String percent) {}
  public record StageProgress(String title, StepState state, String plannedOn, String completedOn) {}
  /** Percentages entered in the project file and the fraction of terminal plan stages have different sources. */
  public record ContractProgressFact(String projectId, String name, List<ReportedPercent> reportedPercents,
      Instant projectUpdatedAt, Integer stagePercent, String executionState, List<StageProgress> stages, Instant planUpdatedAt) {
    public ContractProgressFact { reportedPercents = List.copyOf(reportedPercents); stages = List.copyOf(stages); }
  }
  public record StageFacts(String projectId, String projectName, String projectStatus, String templateName,
      Map<String, String> projectFacts, long planVersion, boolean historical, Step selectedStep,
      String ownerName, Guide templateGuide, List<String> relatedSections, String previousStage, StepState previousState) {}
}
