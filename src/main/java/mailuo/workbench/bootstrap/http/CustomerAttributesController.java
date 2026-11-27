package mailuo.workbench.bootstrap.http;

import jakarta.servlet.http.HttpServletRequest;
import mailuo.workbench.bootstrap.ops.WorkstationDirectoryWriter;
import mailuo.workbench.business.crm.api.CustomerAttributes.Draft;
import mailuo.workbench.business.crm.api.CustomerAttributes.Profile;
import mailuo.workbench.business.crm.api.CustomerAttributes.View;
import mailuo.workbench.business.crm.application.CustomerAttributesService;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.Identity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/crm/customers/{personId}/attributes")
public final class CustomerAttributesController {
  private final CustomerAttributesService attributes;
  private final Identity identity;
  private final WorkstationDirectoryWriter writer;

  public CustomerAttributesController(CustomerAttributesService attributes, Identity identity, WorkstationDirectoryWriter writer) {
    this.attributes = attributes;
    this.identity = identity;
    this.writer = writer;
  }

  @GetMapping
  public View read(@PathVariable String personId, HttpServletRequest request) {
    return attributes.read(actor(request), personId);
  }

  @PutMapping
  public Profile save(@PathVariable String personId, @RequestBody Draft draft, HttpServletRequest request) {
    return writer.call(() -> attributes.save(actor(request), personId, draft));
  }

  private Actor actor(HttpServletRequest request) {
    return identity.currentActor(BearerSessionToken.from(request.getHeader("Authorization")));
  }
}
