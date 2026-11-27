package mailuo.workbench.business.contracts.adapter.in;

import mailuo.workbench.business.contracts.api.ContractFile.Submission;
import mailuo.workbench.business.contracts.application.ContractManagement;
import mailuo.workbench.business.contracts.application.ContractSubmissionUnit;
import mailuo.workbench.platform.directory.api.DirectoryQuery.Position;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.AccessDenied;
import mailuo.workbench.platform.workflow.api.SopInputHandler;
import mailuo.workbench.platform.workflow.api.WorkUnit.Contract;

@SopInputHandler.Entry
public record ContractSubmissionEntry(ContractManagement contracts) implements SopInputHandler.Json<Submission> {
  @Override public Contract<Submission> contract() { return ContractSubmissionUnit.INPUT; }
  @Override public String requestKey(Submission input) { return input.contractId() + ":" + input.revision(); }
  @Override public boolean usesBusinessIdentity() { return true; }
  @Override public boolean canRunDirect(Actor actor) { return true; }
  @Override public boolean canRunAt(Actor actor, Position position) {
    return contracts.canRegister(actor, position.organizationId());
  }

  @Override public void requireTarget(Actor actor, Position position, Submission input) {
    if (position != null && !position.organizationId().equals(contracts.organizationForSubmit(actor, input.contractId())))
      throw new AccessDenied();
  }
}
