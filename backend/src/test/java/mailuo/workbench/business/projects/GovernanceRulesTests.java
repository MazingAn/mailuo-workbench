package mailuo.workbench.business.projects;

import static mailuo.workbench.business.projects.api.ProjectGovernance.Status.*;
import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import mailuo.workbench.business.projects.api.ProjectExecution.*;
import mailuo.workbench.business.projects.api.ProjectGovernance.*;
import mailuo.workbench.business.projects.domain.GovernanceRules;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class GovernanceRulesTests {
  private Edit edit(Kind kind, Status status) {
    return new Edit(0L, "r", kind, "事项", null, status, "owner", "2026-12-01", null, List.of(), false, "处理记录");
  }
  private void path(Kind kind, Status... states) {
    Edit prior = null;
    for (var state : states) {
      var next = edit(kind, state);
      GovernanceRules.transition(prior, next);
      prior = next;
    }
  }

  @Test void allBusinessPathsRequireActualPredecessors() {
    path(Kind.RISK, OPEN, IN_PROGRESS, RESOLVED, CLOSED);
    path(Kind.ISSUE, OPEN, IN_PROGRESS, RESOLVED, CLOSED);
    path(Kind.CHANGE, PROPOSED, IN_REVIEW, APPROVED, IMPLEMENTED);
    path(Kind.CHANGE, PROPOSED, IN_REVIEW, REJECTED);
    path(Kind.DELIVERABLE, DRAFT, SUBMITTED, RETURNED, DRAFT, SUBMITTED, ACCEPTED);
    path(Kind.REVIEW, PENDING, IN_REVIEW, RETURNED, IN_REVIEW, PASSED);
    path(Kind.COMMUNICATION, PLANNED, RECORDED, CLOSED);
    path(Kind.TASK, TODO, IN_PROGRESS, BLOCKED, IN_PROGRESS, DONE);
    assertThrows(IllegalArgumentException.class, () -> path(Kind.RISK, CLOSED));
    assertThrows(IllegalArgumentException.class, () -> path(Kind.CHANGE, PROPOSED, APPROVED));
    assertThrows(IllegalArgumentException.class, () -> GovernanceRules.transition(edit(Kind.RISK, OPEN), edit(Kind.ISSUE, IN_PROGRESS)));
  }

  @Test void requiredMaterialsAndDecisionNotesAreChecked() {
    var accepted = new Edit(2L,"r", Kind.DELIVERABLE, "图纸", null, ACCEPTED, "o", null, null, List.of(), true, "齐套");
    assertThrows(IllegalArgumentException.class, () -> GovernanceRules.transition(edit(Kind.DELIVERABLE, SUBMITTED), accepted));
    var noNote = new Edit(1L,"r", Kind.TASK, "核对", null, IN_PROGRESS, "o", null, null, List.of(), false, null);
    assertThrows(IllegalArgumentException.class, () -> GovernanceRules.transition(edit(Kind.TASK, TODO), noNote));
    assertThrows(IllegalArgumentException.class, () -> GovernanceRules.normalize(new Edit(1L, "r", Kind.RISK, "内容",
        null, OPEN, "o", "2025-02-29", null, List.of(), false, null)));
  }

  @Test void oldPlanPercentagesRemainUnknownUntilReportedAndInvalidValuesAreRejected() {
    var json = JsonMapper.builder().build();
    for (var state : StepState.values()) {
      var old = json.readValue("{\"id\":\"s\",\"state\":\"" + state + "\"}", Step.class);
      if (state == StepState.DONE) assertEquals(100, old.progressPercent());
      else if (state == StepState.TODO) assertEquals(0, old.progressPercent());
      else assertNull(old.progressPercent());
    }
    assertThrows(IllegalArgumentException.class, () -> new Step("s","阶段",null,StepState.IN_PROGRESS,"o",null,null,null,null,100));
    assertNull(new Step("s","阶段",null,StepState.SKIPPED,"o",null,null,null,null,10).progressPercent());
    var carried = json.readTree("{\"id\":\"s\",\"state\":\"TODO\",\"progressPercent\":0}").deepCopy();
    ((tools.jackson.databind.node.ObjectNode)carried).put("state", "DONE");
    assertEquals(100, json.treeToValue(carried,Step.class).progressPercent());
    assertEquals(0, new Step("s","阶段",null,StepState.TODO,"o",null,null,null,null,100).progressPercent());
  }
}
