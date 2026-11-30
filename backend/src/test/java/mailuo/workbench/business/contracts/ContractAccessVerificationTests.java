package mailuo.workbench.business.contracts;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import mailuo.workbench.business.contracts.api.ContractFile.Material;
import mailuo.workbench.business.contracts.api.ContractFile.State;
import mailuo.workbench.business.contracts.api.ContractPermissions;
import mailuo.workbench.business.contracts.api.ContractPermissions.Operation;
import mailuo.workbench.business.contracts.api.ContractRecord;
import mailuo.workbench.business.contracts.application.ContractManagement;
import mailuo.workbench.business.contracts.application.ContractManagement.VerificationStatus;
import mailuo.workbench.business.contracts.port.out.ContractMaterials;
import mailuo.workbench.business.crm.api.CrmPositionAccess;
import mailuo.workbench.platform.evidence.api.OriginalBlob;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.ContentLabel;
import mailuo.workbench.platform.identity.application.AccessControl;
import mailuo.workbench.platform.identity.application.PermissionCatalog;
import mailuo.workbench.platform.identity.api.AccessGrant;
import mailuo.workbench.platform.identity.api.AccessRole;
import mailuo.workbench.platform.identity.port.out.AccessStore;
import org.junit.jupiter.api.Test;

class ContractAccessVerificationTests {
  private final PermissionCatalog catalog = new PermissionCatalog(List.of(ContractPermissions.module()));
  private final AccessRole finance = new AccessRole("contract-finance", "合同财务",
      Set.of(ContractPermissions.FINANCE), true, 1);
  private final AccessControl access = new AccessControl(new FinanceGrants(finance), null, Clock.systemUTC(), catalog);
  private final HashMap<String, Set<ContentLabel>> labels = new HashMap<>();

  @Test void contractModuleIsDiscoveredAndUsedForValidationAndSessionPermissions() {
    assertTrue(catalog.actions().contains(ContractPermissions.TECHNICAL));
    assertDoesNotThrow(() -> catalog.requireKnown(finance.permissions()));
    assertThrows(IllegalArgumentException.class, () -> catalog.requireKnown(Set.of("contracts.unknown")));
    assertTrue(access.resolve(new Actor("admin", true)).globalPermissions().contains(ContractPermissions.FINANCE));
  }

  @Test void verificationUsesTheSameDepartmentAndLabelRulesAsFinanceRead() {
    var contracts = management(state(null, false), false);
    var employee = access.resolve(new Actor("finance"));
    var otherDepartment = access.resolve(new Actor("other"));
    labels.put("finance", Set.of(ContentLabel.FINANCE));
    labels.put("other", Set.of(ContentLabel.FINANCE));

    assertEquals("100.00", contracts.finance(employee, "contract").amount());
    assertEquals(VerificationStatus.ALLOWED, contracts.verifyAccess(employee, "contract", Operation.READ_FINANCE).status());
    assertEquals(VerificationStatus.DENIED, contracts.verifyAccess(employee, "contract", Operation.READ_TECHNICAL).status());
    assertEquals(VerificationStatus.DENIED, contracts.verifyAccess(employee, "contract", Operation.OPEN_ORIGINAL).status());
    assertEquals(VerificationStatus.DENIED, contracts.verifyAccess(employee, "contract", Operation.SUBMIT).status());
    assertEquals(VerificationStatus.DENIED, contracts.verifyAccess(otherDepartment, "contract", Operation.READ_FINANCE).status());

    labels.remove("finance");
    assertThrows(ContractManagement.Missing.class, () -> contracts.finance(employee, "contract"));
    assertEquals(VerificationStatus.DENIED, contracts.verifyAccess(employee, "contract", Operation.READ_FINANCE).status());
  }

  @Test void verificationDoesNotRecoverUnlinkedApprovalsOrWriteContractData() {
    var contracts = management(state("author", true), false);
    var reviewer = access.resolve(new Actor("reviewer", true));
    labels.put("reviewer", Set.of(ContentLabel.FINANCE, ContentLabel.TECHNICAL));
    assertEquals(VerificationStatus.UNAVAILABLE, contracts.verifyAccess(reviewer, "contract", Operation.OPEN_ORIGINAL).status());
    assertTrue(contracts.verificationTargets(reviewer, 0, 1).isEmpty());
    assertTrue(contracts.exactNames(reviewer, List.of(state("author",true).record().title()), 8).isEmpty());
    assertThrows(ContractManagement.Missing.class, () -> contracts.resourceFacts(reviewer, "contract"));
    assertThrows(ContractManagement.Missing.class, () -> contracts.readOnlyItem(reviewer, "contract"));
  }

  @Test void submissionVerificationChecksOwnerMaintenanceRightsAndMaterials() {
    var owner = access.resolve(new Actor("author", true));
    labels.put("author", Set.of(ContentLabel.FINANCE, ContentLabel.TECHNICAL));
    assertEquals(VerificationStatus.ALLOWED,
        management(state(null, true), true).verifyAccess(owner, "contract", Operation.SUBMIT).status());
    assertEquals(VerificationStatus.DENIED,
        management(state(null, false), true).verifyAccess(owner, "contract", Operation.SUBMIT).status());
    assertEquals(VerificationStatus.DENIED,
        management(state(null, true), false).verifyAccess(owner, "contract", Operation.SUBMIT).status());
  }

  private ContractManagement management(State state, boolean canMaintain) {
    var positions = new CrmPositionAccess() {
      public Set<String> readableOrganizations(Actor actor) { return Set.of(); }
      public boolean canRead(Actor actor, String org) { return false; }
      public boolean canMaintain(Actor actor, String org) { return canMaintain; }
      public void requireMaintain(Actor actor, String org) { throw new AssertionError("unexpected write"); }
    };
    return new ContractManagement(new ReadOnlyMaterials(state), null, positions, access,
        (actor, required) -> labels.getOrDefault(actor.employeeId(), Set.of()).containsAll(required), null, null);
  }

  private State state(String submittedBy, boolean hasOriginal) {
    var original = hasOriginal ? new OriginalBlob("0".repeat(64), 10) : null;
    var material = new Material(1, "100.00", "CNY", "第二条", "技术摘录", "第三条", "合同.txt", original, null);
    return new State(new ContractRecord("contract", "NO-1", "测试合同", "customer", 1), "business", material,
        submittedBy, null, material);
  }

  private record FinanceGrants(AccessRole role) implements AccessStore {
    public List<AccessRole> roles() { return List.of(role); }
    public List<AccessGrant> grants(String personId) {
      return List.of(new AccessGrant(UUID.randomUUID(), personId, role.id(), AccessGrant.Scope.DEPARTMENT,
          Set.of("finance".equals(personId) ? "business" : "other"), "admin", null));
    }
    public void saveRole(AccessRole role) { throw new AssertionError("unexpected write"); }
    public UUID grant(AccessGrant grant, UUID requestId) { throw new AssertionError("unexpected write"); }
    public void revoke(UUID id) { throw new AssertionError("unexpected write"); }
  }

  private record ReadOnlyMaterials(State row) implements ContractMaterials {
    public Optional<State> state(String id) { return row.record().id().equals(id) ? Optional.of(row) : Optional.empty(); }
    public Optional<SubmittedVersion> submittedVersion(String id, long revision) { return Optional.empty(); }
    public List<State> forCustomer(String customerId) { return List.of(row); }
    public java.util.stream.Stream<State> named(List<String> terms) {
      return terms.contains(row.record().title()) || terms.contains(row.record().number()) ? java.util.stream.Stream.of(row) : java.util.stream.Stream.empty();
    }
    public Set<String> organizations() { return Set.of(row.organizationId()); }
    public List<State> after(String cursor, int limit, Set<String> orgs, boolean legacy, boolean reviewOnly,
        mailuo.workbench.business.contracts.api.ContractLifecycle.Status fulfillmentStatus) {
      return cursor.isEmpty() && orgs.contains(row.organizationId()) ? List.of(row) : List.of();
    }
    public void save(State before, String org, Material next, Material published) { throw new AssertionError("unexpected write"); }
    public void delete(State before, String employee, java.time.Instant at) { throw new AssertionError("unexpected write"); }
    public void freeze(State before, String submitter) { throw new AssertionError("unexpected write"); }
    public void archive(State state) { throw new AssertionError("unexpected write"); }
    public void link(State before, String approvalId) { throw new AssertionError("unexpected write"); }
  }
}
