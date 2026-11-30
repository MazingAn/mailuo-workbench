package mailuo.workbench.bootstrap.http;

import java.util.List;
import mailuo.workbench.bootstrap.ops.PositionWorkbenches;
import mailuo.workbench.bootstrap.ops.WorkstationDirectoryWriter;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import mailuo.workbench.platform.identity.api.Identity;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
public final class PositionWorkbenchController {
  private final Identity identity;
  private final PositionWorkbenches boards;
  private final WorkstationDirectoryWriter writer;

  public PositionWorkbenchController(Identity identity, PositionWorkbenches boards, WorkstationDirectoryWriter writer) {
    this.identity = identity; this.boards = boards; this.writer = writer;
  }
  public record Update(String templateId, List<String> componentIds, Long version) {}

  @GetMapping("/me/workbench")
  public ResponseEntity<List<PositionWorkbenches.Board>> mine(
      @RequestHeader(value=HttpHeaders.AUTHORIZATION,required=false) String token) {
    return ResponseEntity.ok().cacheControl(CacheControl.noStore())
        .body(boards.mine(identity.currentActor(BearerSessionToken.from(token))));
  }
  @GetMapping("/admin/positions/{positionId}/workbench")
  public ResponseEntity<PositionWorkbenches.EditView> edit(@PathVariable String positionId,
      @RequestHeader(value=HttpHeaders.AUTHORIZATION,required=false) String token) {
    return ResponseEntity.ok().cacheControl(CacheControl.noStore())
        .body(boards.edit(identity.currentActor(BearerSessionToken.from(token)),positionId));
  }
  @PutMapping("/admin/positions/{positionId}/workbench")
  public ResponseEntity<PositionWorkbenches.EditView> save(@PathVariable String positionId, @RequestBody Update form,
      @RequestHeader(value=HttpHeaders.AUTHORIZATION,required=false) String token) {
    if(form.version()==null) throw new IllegalArgumentException("请提供原配置版本");
    return ResponseEntity.ok().cacheControl(CacheControl.noStore())
        .body(writer.call(() -> boards.save(identity.currentActor(BearerSessionToken.from(token)),positionId,
            form.templateId(),form.componentIds(),form.version())));
  }
}
