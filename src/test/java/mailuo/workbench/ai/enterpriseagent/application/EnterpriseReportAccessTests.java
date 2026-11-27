package mailuo.workbench.ai.enterpriseagent.application;

import static org.junit.jupiter.api.Assertions.*;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.ResourceAccess;
import org.junit.jupiter.api.Test;

class EnterpriseReportAccessTests {
  private final ResourceAccess employeeGrants = new ResourceAccess() {
    public boolean permits(Actor actor, String action, String organizationId, String personId) {
      throw new AssertionError("服务凭据不使用员工授权");
    }
    public void require(Actor actor, String action, String organizationId, String personId) {
      throw new AssertionError("服务凭据不使用员工授权");
    }
  };

  @Test
  void serviceAccessIsOptInAndUsesTheWholeCredential() {
    var disabled = new EnterpriseReportAccess("", employeeGrants);
    assertThrows(EnterpriseReportAccess.InvalidCredential.class, () -> disabled.authenticateService("Bearer "));
    assertThrows(IllegalArgumentException.class, () -> new EnterpriseReportAccess("short", employeeGrants));

    var token = java.util.UUID.randomUUID().toString();
    var access = new EnterpriseReportAccess(token, employeeGrants);
    assertEquals(EnterpriseReportAccess.SERVICE_ID, access.authenticateService("Bearer " + token));
    assertThrows(EnterpriseReportAccess.InvalidCredential.class, () -> access.authenticateService(token));
    assertThrows(EnterpriseReportAccess.InvalidCredential.class, () -> access.authenticateService("Bearer " + token + "X"));
  }
}
