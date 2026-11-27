package mailuo.workbench.bootstrap.http;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Set;
import mailuo.workbench.bootstrap.ops.WorkstationDirectoryWriter;
import mailuo.workbench.business.workforce.api.CommercialStaff.*;
import mailuo.workbench.business.workforce.application.CommercialWorkforce;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.Identity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
public final class CommercialWorkforceController {
  public record PositionChange(Long version, Set<Capability> capabilities) {}
  public record ProfileChange(Long version, String region, String industry, String channel) {}
  private final CommercialWorkforce staff;
  private final WorkstationDirectoryWriter writer;
  private final Identity identity;

  public CommercialWorkforceController(CommercialWorkforce staff, WorkstationDirectoryWriter writer, Identity identity) {
    this.staff = staff;
    this.writer = writer;
    this.identity = identity;
  }

  private Actor actor(HttpServletRequest r) {
    return identity.currentActor(BearerSessionToken.from(r.getHeader("Authorization")));
  }

  private static long version(Long value) {
    if (value == null || value < 0) throw new IllegalArgumentException("请提交当前版本号");
    return value;
  }

  @GetMapping("/crm/context")
  public Context context(HttpServletRequest r) { return staff.context(actor(r)); }

  @GetMapping("/admin/crm/positions")
  public List<PositionView> positions(HttpServletRequest r) { return staff.positions(actor(r)); }

  @PutMapping("/admin/crm/positions/{id}")
  public PositionView configure(HttpServletRequest r, @PathVariable String id, @RequestBody PositionChange input) {
    return writer.call(() -> staff.configure(actor(r), id, version(input.version()), input.capabilities()));
  }

  @GetMapping("/crm/me/marketing-profile")
  public MarketingProfile profile(HttpServletRequest r) { return staff.profile(actor(r)); }

  @PutMapping("/crm/me/marketing-profile")
  public MarketingProfile saveProfile(HttpServletRequest r, @RequestBody ProfileChange input) {
    return writer.call(() -> staff.saveProfile(actor(r), version(input.version()), input.region(), input.industry(), input.channel()));
  }
}
