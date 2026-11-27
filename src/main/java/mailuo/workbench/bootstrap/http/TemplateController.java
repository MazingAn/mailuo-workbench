package mailuo.workbench.bootstrap.http;

import java.util.List;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.Identity;
import mailuo.workbench.platform.identity.application.AccessControl;
import mailuo.workbench.platform.identity.api.AccessDenied;
import mailuo.workbench.platform.templates.application.OrganizationTemplates;
import mailuo.workbench.platform.templates.application.OrganizationTemplates.Template;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/templates")
public final class TemplateController {
  private final Identity identity;
  private final OrganizationTemplates organizations;

  public TemplateController(Identity identity, OrganizationTemplates organizations) {
    this.identity = identity;
    this.organizations = organizations;
  }

  @GetMapping("/organizations")
  public ResponseEntity<List<Template>> organizations(
      @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
    var actor = identity.currentActor(BearerSessionToken.from(authorization));
    if (!actor.hasPermission(Actor.MANAGE_DIRECTORY)) throw new AccessDenied();
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(organizations.published());
  }
}
