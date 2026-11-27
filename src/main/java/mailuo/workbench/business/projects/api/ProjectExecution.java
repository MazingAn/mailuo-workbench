package mailuo.workbench.business.projects.api;
import java.time.Instant;
import java.util.List;
public final class ProjectExecution {
  private ProjectExecution() {}
  public enum StepState { TODO, IN_PROGRESS, BLOCKED, DONE, SKIPPED }
  public record Step(String id, String title, String guidance, StepState state, String ownerId,
      String plannedOn, String completedOn, String evidence, String note) {}
  public record Plan(String projectId, long version, boolean historical, List<Step> steps, String updatedBy, Instant updatedAt) {
    public Plan { steps = List.copyOf(steps); }
  }
  public record Change(long version, boolean historical, List<Step> steps) {}
  public record View(Plan plan, String state, int progress, String nextStepId, boolean canManage) {}
}
