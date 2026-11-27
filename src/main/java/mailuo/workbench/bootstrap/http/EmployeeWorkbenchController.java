package mailuo.workbench.bootstrap.http;

import mailuo.workbench.platform.directory.api.DirectoryQuery;
import mailuo.workbench.bootstrap.ops.StandingSops;
import org.springframework.web.util.UriComponentsBuilder;
import mailuo.workbench.platform.identity.api.Identity;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

@RestController
public final class EmployeeWorkbenchController {
    public record StandingTask(String organizationId, String positionId, String positionName, String sopId,
                               Integer version, String sopName, String inputType, boolean canRun, String runPath) {
        static StandingTask from(StandingSops.Entry entry) {
            String path = entry.canRun() ? UriComponentsBuilder.fromPath("/api/v1/me/standing-tasks/runs")
                    .queryParam("positionId", "{position}").queryParam("sopId", "{sop}")
                    .queryParam("version", "{version}").encode()
                    .buildAndExpand(entry.positionId(), entry.sopId(), entry.version()).toUriString() : null;
            return new StandingTask(entry.organizationId(), entry.positionId(), entry.positionName(),
                    entry.sopId(), entry.version(), entry.sopName(), entry.inputType(), entry.canRun(), path);
        }
    }
    public enum AppointmentStatus { UPCOMING, ACTIVE, ENDED }
    public record MyAppointment(String personId, String organizationId, String organizationName,
                                String positionId, String positionName, Instant effectiveFrom,
                                Instant effectiveUntil, AppointmentStatus status) {}

    private final Identity identity;
    private final DirectoryQuery directory;
    private final Clock clock;
    private final StandingSops standingSops;

    public EmployeeWorkbenchController(Identity identity, DirectoryQuery directory, Clock clock, StandingSops standingSops) {
        this.identity = identity;
        this.directory = directory;
        this.clock = clock;
        this.standingSops = standingSops;
    }

    @GetMapping("/api/v1/me/appointments")
    public ResponseEntity<List<MyAppointment>> appointments(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        var employee = identity.currentActor(BearerSessionToken.from(authorization));
        var at = clock.instant();
        var organizationNames = new HashMap<String, String>();
        var positionNames = new HashMap<String, String>();
        var entries = new ArrayList<MyAppointment>();
        for (var appointment : directory.appointmentHistory(employee.employeeId())) {
            var organizationName = organizationNames.computeIfAbsent(appointment.organizationId(),
                    id -> directory.findOrganization(id).map(DirectoryQuery.Organization::displayName).orElse(id));
            var positionName = positionNames.computeIfAbsent(appointment.positionId(),
                    id -> directory.findPosition(id).map(DirectoryQuery.Position::displayName).orElse(id));
            var status = appointment.effectiveAt(at) ? AppointmentStatus.ACTIVE
                    : at.isBefore(appointment.effectiveFrom()) ? AppointmentStatus.UPCOMING : AppointmentStatus.ENDED;
            entries.add(new MyAppointment(appointment.personId(), appointment.organizationId(), organizationName,
                    appointment.positionId(), positionName, appointment.effectiveFrom(), appointment.effectiveUntil(), status));
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(entries);
    }

    @GetMapping("/api/v1/me/standing-tasks")
    public ResponseEntity<List<StandingTask>> standingTasks(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        var employee = identity.currentActor(BearerSessionToken.from(authorization));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(standingSops.forEmployee(employee).stream().map(StandingTask::from).toList());
    }

}
