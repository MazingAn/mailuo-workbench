package mailuo.workbench.bootstrap.http;

import jakarta.servlet.http.HttpServletRequest;
import java.time.LocalDate;
import mailuo.workbench.business.workrecords.api.WorkRecords.*;
import mailuo.workbench.business.workrecords.application.PersonalWorkRecords;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import mailuo.workbench.platform.identity.application.SessionAuthenticator;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/me/work-records")
public final class PersonalWorkRecordsController {
  private final PersonalWorkRecords records;
  private final SessionAuthenticator identity;
  public PersonalWorkRecordsController(PersonalWorkRecords records, SessionAuthenticator identity) {
    this.records = records;
    this.identity = identity;
  }
  private Actor actor(HttpServletRequest request) {
    return identity.currentActor(BearerSessionToken.from(request.getHeader("Authorization")));
  }
  @GetMapping public Week week(HttpServletRequest request, @RequestParam LocalDate day) {
    return records.week(actor(request), day);
  }
  @GetMapping("/draft") public Draft draft(HttpServletRequest request, @RequestParam LocalDate day) {
    return records.draft(actor(request), day);
  }
  @PutMapping("/{id}") public Entry save(HttpServletRequest request, @PathVariable String id, @RequestBody Input input) {
    return records.save(actor(request), id, input);
  }
}
