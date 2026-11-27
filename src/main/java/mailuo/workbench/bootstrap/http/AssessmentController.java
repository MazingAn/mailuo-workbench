package mailuo.workbench.bootstrap.http;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.List;
import mailuo.workbench.bootstrap.ops.WorkstationDirectoryWriter;
import mailuo.workbench.platform.directory.application.Assessments;
import mailuo.workbench.platform.directory.domain.EmployeeAssessment;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import mailuo.workbench.platform.identity.application.SessionAuthenticator;
import org.springframework.web.bind.annotation.*;

@RestController
public final class AssessmentController {
  private final Assessments assessments;
  private final SessionAuthenticator identity;
  private final WorkstationDirectoryWriter writer;

  public AssessmentController(
      Assessments assessments, SessionAuthenticator identity, WorkstationDirectoryWriter writer) {
    this.assessments = assessments;
    this.identity = identity;
    this.writer = writer;
  }

  public record Subject(String personId) {}

  public record Record(
      String personId,
      String instrument,
      String instrumentVersion,
      Instant assessedAt,
      String result,
      String reportRef,
      String consentRef) {}

  @PostMapping("/api/v1/admin/assessments/read")
  public List<EmployeeAssessment> read(HttpServletRequest r, @RequestBody Subject b) {
    return assessments.read(
        identity.currentActor(BearerSessionToken.from(r.getHeader("Authorization"))), b.personId());
  }

  @GetMapping("/api/v1/me/assessments")
  public List<EmployeeAssessment> mine(HttpServletRequest r) {
    var actor = identity.currentActor(BearerSessionToken.from(r.getHeader("Authorization")));
    return assessments.read(actor, actor.employeeId());
  }

  @PostMapping("/api/v1/admin/assessments/record")
  public void record(HttpServletRequest r, @RequestBody Record b) {
    var actor = identity.currentActor(BearerSessionToken.from(r.getHeader("Authorization")));
    writer.run(
        () ->
            assessments.record(
                actor,
                b.personId(),
                b.instrument(),
                b.instrumentVersion(),
                b.assessedAt(),
                b.result(),
                b.reportRef(),
                b.consentRef()));
  }
}
