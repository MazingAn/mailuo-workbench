package mailuo.workbench.business.crm.application;

import java.util.List;
import mailuo.workbench.business.crm.api.CustomerCard;
import mailuo.workbench.platform.workflow.api.ComponentDefinition;
import mailuo.workbench.platform.workflow.api.SopDefinition;
import mailuo.workbench.platform.workflow.api.WorkUnit;

public final class CustomerCreationUnit {
  private static final SopDefinition.Step CREATE = new SopDefinition.Step("crm.customer.create", 1);
  public static final WorkUnit.Contract<CustomerCard> INPUT =
      new WorkUnit.Contract<>("crm.customer.create-input.v1", CustomerCard.class);
  public static final WorkUnit.Contract<CustomerCard> OUTPUT =
      new WorkUnit.Contract<>("crm.customer.card.v1", CustomerCard.class);

  private CustomerCreationUnit() {}

  public static WorkUnit<CustomerCard, CustomerCard> create(CrmCustomers customers) {
    return WorkUnit.recoverable(CREATE.unitId(), CREATE.version(), "建立客户档案", INPUT, OUTPUT,
        (context, input) -> customers.create(context.actor(), input, context.operationKey()),
        (context, input) -> customers.committedCreation(context.actor(), input, context.operationKey()));
  }

  public static SopDefinition example() {
    return new SopDefinition("crm-customer-create", 1, "建立客户档案", List.of(CREATE));
  }

  public static ComponentDefinition component() {
    return new ComponentDefinition("crm-customer-registration", 1, "客户建档", INPUT.id(), OUTPUT.id(),
        List.of(CREATE), "CRM-01");
  }
}
