package mailuo.workbench.business.workforce.application;

import java.util.List;
import mailuo.workbench.business.workforce.api.MarketFollowUp.Input;
import mailuo.workbench.business.workforce.api.MarketFollowUp.Item;
import mailuo.workbench.platform.workflow.api.ComponentDefinition;
import mailuo.workbench.platform.workflow.api.SopDefinition;
import mailuo.workbench.platform.workflow.api.WorkUnit;

public final class MarketFollowUpUnit {
  public static final WorkUnit.Contract<Input> INPUT = new WorkUnit.Contract<>("workforce.follow-up.input.v1", Input.class);
  public static final WorkUnit.Contract<Item> OUTPUT = new WorkUnit.Contract<>("workforce.follow-up.item.v1", Item.class);
  private static final SopDefinition.Step RECORD = new SopDefinition.Step("workforce.follow-up.record", 1);

  private MarketFollowUpUnit() {}

  public static WorkUnit<Input, Item> create(MarketFollowUps followUps) {
    return WorkUnit.recoverable(RECORD.unitId(), RECORD.version(), "登记客户跟进", INPUT, OUTPUT,
        (context, input) -> followUps.record(context.actor(), input),
        (context, input) -> followUps.readCommitted(context.actor(), input));
  }

  public static ComponentDefinition component() {
    return new ComponentDefinition("market-staff-management", 1, "市场人员管理", INPUT.id(), OUTPUT.id(),
        List.of(RECORD), "CRM-04");
  }

  public static SopDefinition sop() {
    var component = component();
    return new SopDefinition("market-customer-follow-up", 1, "登记客户跟进",
        List.of(new SopDefinition.Step(component.id(), component.version(), SopDefinition.Kind.COMPONENT)));
  }
}
