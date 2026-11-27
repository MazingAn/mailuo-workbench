package mailuo.workbench.business.workforce.adapter.in;

import mailuo.workbench.business.workforce.api.MarketFollowUp.Input;
import mailuo.workbench.business.crm.api.MarketPositions;
import mailuo.workbench.business.workforce.application.MarketFollowUpUnit;
import mailuo.workbench.platform.directory.api.DirectoryQuery.Position;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.workflow.api.SopInputHandler;
import mailuo.workbench.platform.workflow.api.WorkUnit.Contract;

@SopInputHandler.Entry
public record MarketFollowUpEntry(MarketPositions positions) implements SopInputHandler.Json<Input> {
  @Override public Contract<Input> contract() { return MarketFollowUpUnit.INPUT; }
  @Override public String requestKey(Input input) { return input.requestId(); }
  @Override public boolean canRunDirect(Actor actor) { return true; }
  @Override public boolean canRunAt(Actor actor, Position position) {
    return position.organizationId().equals(positions.currentPositions(actor).get(position.id()));
  }
}
