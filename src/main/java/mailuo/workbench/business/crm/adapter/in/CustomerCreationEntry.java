package mailuo.workbench.business.crm.adapter.in;

import mailuo.workbench.business.crm.api.CrmPositionAccess;
import mailuo.workbench.business.crm.application.CustomerCreationUnit;
import mailuo.workbench.platform.directory.api.DirectoryQuery.Position;
import mailuo.workbench.business.crm.api.CustomerCard;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.AccessDenied;
import mailuo.workbench.platform.workflow.api.SopInputHandler;
import mailuo.workbench.platform.workflow.api.WorkUnit.Contract;

@SopInputHandler.Entry
public record CustomerCreationEntry(CrmPositionAccess positions) implements SopInputHandler.Json<CustomerCard> {
  @Override public Contract<CustomerCard> contract() { return CustomerCreationUnit.INPUT; }
  @Override public String requestKey(CustomerCard input) { return input.id(); }
  @Override public boolean usesBusinessIdentity() { return true; }

  @Override public Object fingerprintInput(CustomerCard input) {
    if (input.type() == CustomerCard.Type.PERSON)
      return new PersonFingerprint(input.id(), input.name(), input.organizationId(), input.categoryId(), input.contactName(),
          input.phone(), input.email(), input.notes(), input.enabled(), input.version(), input.type(), input.companyId());
    if (input.rating() != null || input.aliases() != null && !input.aliases().isEmpty()) return input;
    // 已发布的建档 SOP 按原报文生成运行键，旧企业客户继续读回原回执。
    return new CompanyFingerprint(input.id(), input.name(), input.organizationId(), input.categoryId(),
        input.contactName(), input.phone(), input.email(), input.notes(), input.enabled(), input.version());
  }

  private record CompanyFingerprint(String id, String name, String organizationId, String categoryId,
      String contactName, String phone, String email, String notes, boolean enabled, long version) {}
  private record PersonFingerprint(String id, String name, String organizationId, String categoryId,
      String contactName, String phone, String email, String notes, boolean enabled, long version,
      CustomerCard.Type type, String companyId) {}
  @Override public boolean canRunDirect(Actor actor) { return true; }
  @Override public boolean canRunAt(Actor actor, Position position) {
    return positions.canMaintain(actor, position.organizationId());
  }

  @Override public void requireTarget(Actor actor, Position position, CustomerCard input) {
    if (position != null && !position.organizationId().equals(input.organizationId())) throw new AccessDenied();
  }
}
