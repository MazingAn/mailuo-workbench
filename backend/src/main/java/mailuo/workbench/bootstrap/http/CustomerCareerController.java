package mailuo.workbench.bootstrap.http;

import jakarta.servlet.http.HttpServletRequest;
import mailuo.workbench.bootstrap.ops.WorkstationDirectoryWriter;
import mailuo.workbench.business.crm.api.CustomerCareer.Appointment;
import mailuo.workbench.business.crm.api.CustomerCareer.Page;
import mailuo.workbench.business.crm.application.CustomerCareers;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.Identity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/crm/customers/{personId}/career")
public final class CustomerCareerController {
  private final CustomerCareers careers;
  private final Identity identity;
  private final WorkstationDirectoryWriter writer;

  public CustomerCareerController(CustomerCareers careers, Identity identity, WorkstationDirectoryWriter writer) {
    this.careers = careers;
    this.identity = identity;
    this.writer = writer;
  }

  private Actor actor(HttpServletRequest request) {
    return identity.currentActor(BearerSessionToken.from(request.getHeader("Authorization")));
  }

  @GetMapping("/appointments")
  public Page<Appointment> appointments(@PathVariable String personId, @RequestParam(defaultValue = "0") int offset,
      @RequestParam(defaultValue = "20") int limit, HttpServletRequest request) {
    return careers.appointments(actor(request), personId, offset, limit);
  }

  @PutMapping("/appointments")
  public Appointment saveAppointment(@PathVariable String personId, @RequestBody Appointment item, HttpServletRequest request) {
    return writer.call(() -> careers.saveAppointment(actor(request), personId, item));
  }

}
