package mailuo.workbench.bootstrap.http;

import java.util.List;
import mailuo.workbench.platform.directory.api.WorkplacePeople;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import mailuo.workbench.platform.identity.api.Identity;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/me/workplace-directory")
public final class WorkplaceDirectoryController {
  private final Identity identity;
  private final WorkplacePeople directory;

  public WorkplaceDirectoryController(Identity identity, WorkplacePeople directory) {
    this.identity = identity;
    this.directory = directory;
  }

  @GetMapping("/people")
  public ResponseEntity<List<WorkplacePeople.Person>> people(
      @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
    var actor = identity.currentActor(BearerSessionToken.from(authorization));
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(directory.list(actor));
  }

  @GetMapping("/roster")
  public ResponseEntity<WorkplacePeople.Roster> roster(
      @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
    var actor = identity.currentActor(BearerSessionToken.from(authorization));
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(directory.roster(actor));
  }

  @GetMapping("/department-manager")
  public ResponseEntity<WorkplacePeople.DepartmentManager> departmentManager(
      @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
      @RequestParam String department) {
    var actor = identity.currentActor(BearerSessionToken.from(authorization));
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(directory.departmentManager(actor, department));
  }
}
