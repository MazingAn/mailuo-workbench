package mailuo.workbench.bootstrap.http;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import mailuo.workbench.bootstrap.ops.DirectoryAdminOperations;
import mailuo.workbench.business.contracts.api.ContractPermissions;
import mailuo.workbench.business.contracts.api.ContractPermissions.Operation;
import mailuo.workbench.business.contracts.api.ContractPermissions.Part;
import mailuo.workbench.business.contracts.api.ContractPermissions.VerifiableOperation;
import mailuo.workbench.business.contracts.application.ContractManagement;
import mailuo.workbench.business.contracts.application.ContractManagement.Verification;
import mailuo.workbench.business.contracts.application.ContractManagement.VerificationStatus;
import mailuo.workbench.business.contracts.application.ContractManagement.VerificationTarget;
import mailuo.workbench.platform.directory.api.DirectoryQuery;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.Identity;
import mailuo.workbench.platform.identity.application.AccessControl;
import mailuo.workbench.platform.identity.port.out.AccountAdminStore;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin/access/contracts")
public final class ContractAccessVerificationController {
  private final Identity identity;
  private final AccessControl access;
  private final AccountAdminStore accounts;
  private final DirectoryQuery directory;
  private final DirectoryAdminOperations people;
  private final ContractManagement contracts;

  public ContractAccessVerificationController(Identity identity, AccessControl access,
      AccountAdminStore accounts, DirectoryQuery directory, DirectoryAdminOperations people, ContractManagement contracts) {
    this.identity = identity;
    this.access = access;
    this.accounts = accounts;
    this.directory = directory;
    this.people = people;
    this.contracts = contracts;
  }

  private Actor authorize(HttpServletRequest request) {
    var actor = identity.currentActor(BearerSessionToken.from(request.getHeader(HttpHeaders.AUTHORIZATION)));
    access.require(actor, "permissions.manage", null, null);
    return actor;
  }

  public record Options(List<VerificationTarget> contracts, List<VerifiableOperation> operations, List<Part> parts) {}

  @GetMapping
  public ResponseEntity<Options> options(HttpServletRequest request,
      @RequestParam(defaultValue = "0") int offset, @RequestParam(defaultValue = "50") int limit) {
    var actor = authorize(request);
    var options = new Options(contracts.verificationTargets(actor, offset, limit), ContractPermissions.OPERATIONS, ContractPermissions.PARTS);
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(options);
  }

  public record Check(String personId, String contractId, Operation operation) {}

  @PostMapping("/verify")
  public ResponseEntity<Verification> verify(HttpServletRequest request, @RequestBody Check input) {
    authorize(request);
    if (input.personId() == null || input.personId().isBlank() || input.contractId() == null
        || input.contractId().isBlank() || input.operation() == null)
      throw new IllegalArgumentException("请选择员工、操作和合同");
    var personId = input.personId().strip();
    people.requireOrdinaryPerson(personId);
    Verification result;
    var account = accounts.accountSummary(personId);
    if (account.isEmpty() || !account.get().enabled() || directory.findPerson(personId).isEmpty()) {
      result = new Verification(VerificationStatus.DENIED, "员工没有可用的登录账号");
    } else {
      result = contracts.verifyAccess(access.resolve(new Actor(personId)), input.contractId().strip(), input.operation());
    }
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
  }
}
