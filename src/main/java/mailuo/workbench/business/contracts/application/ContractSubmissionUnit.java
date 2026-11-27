package mailuo.workbench.business.contracts.application;

import java.util.List;
import mailuo.workbench.business.contracts.api.ContractFile.*;
import mailuo.workbench.platform.workflow.api.*;

public final class ContractSubmissionUnit {
  private ContractSubmissionUnit() {}
  public static final WorkUnit.Contract<Submission> INPUT = new WorkUnit.Contract<>("contracts.submission.v1", Submission.class);
  public static final WorkUnit.Contract<Item> OUTPUT = new WorkUnit.Contract<>("contracts.item.v1", Item.class);
  private static final SopDefinition.Step STEP = new SopDefinition.Step("contracts.submit",1);
  public static WorkUnit<Submission, Item> create(ContractManagement contracts) {
    return WorkUnit.recoverable(STEP.unitId(),1,"核对合同并送审",INPUT,OUTPUT,
        (context,input) -> contracts.submitForWorkflow(context.actor(),input),
        (context,input) -> contracts.committedSubmission(context.actor(),input));
  }
  public static ComponentDefinition component() {
    return new ComponentDefinition("contracts-management",1,"合同管理",INPUT.id(),OUTPUT.id(),List.of(STEP),"CON-02");
  }
  public static SopDefinition sop() {
    return new SopDefinition("contracts-submit",1,"合同材料核对送审", List.of(
        new SopDefinition.Step("contracts-management",1,SopDefinition.Kind.COMPONENT)));
  }
}
