package mailuo.workbench.bootstrap.http;

import static mailuo.workbench.business.meetings.api.MeetingFile.*;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import mailuo.workbench.ai.modelgateway.api.MeetingBudget;
import mailuo.workbench.ai.modelgateway.api.ModelExecution;
import mailuo.workbench.ai.modelgateway.application.MeetingBudgets;
import mailuo.workbench.bootstrap.ops.WorkstationDirectoryWriter;
import mailuo.workbench.business.meetings.application.SmartMeetings;
import mailuo.workbench.business.meetings.port.out.MeetingAnalyst;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.Identity;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/meetings")
public final class MeetingController {
  private final SmartMeetings meetings;
  private final Identity identity;
  private final WorkstationDirectoryWriter writer;
  private final MeetingBudgets budgets;
  public MeetingController(SmartMeetings meetings, Identity identity, WorkstationDirectoryWriter writer, MeetingBudgets budgets) {
    this.meetings = meetings; this.identity = identity; this.writer = writer; this.budgets = budgets;
  }
  private Actor actor(HttpServletRequest request) {
    return identity.currentActor(BearerSessionToken.from(request.getHeader("Authorization")));
  }
  @GetMapping("/budget") public MeetingBudget.Snapshot budget(HttpServletRequest r) {
    return budgets.read(actor(r));
  }
  @PutMapping("/budget") public MeetingBudget.Snapshot budget(HttpServletRequest r, @RequestBody MeetingBudget.Settings settings) {
    return budgets.update(actor(r), settings);
  }
  @GetMapping("/my-minutes") public List<PublishedMinutes> publishedToMe(HttpServletRequest request) {
    return meetings.publishedToMe(actor(request));
  }
  @GetMapping("/participants") public List<Person> participants(HttpServletRequest r, @RequestParam(defaultValue = "") String q) {
    return meetings.participants(actor(r), q);
  }
  @GetMapping("/calendar") public List<CalendarBlock> calendar(HttpServletRequest r, @RequestParam Instant from, @RequestParam Instant to) {
    return meetings.calendar(actor(r), from, to);
  }
  @PostMapping("/calendar") public CalendarBlock addBlock(HttpServletRequest r, @RequestBody CalendarBlock block) {
    return writer.call(() -> meetings.addBlock(actor(r), block));
  }
  @DeleteMapping("/calendar/{id}") @ResponseStatus(HttpStatus.NO_CONTENT)
  public void removeBlock(HttpServletRequest r, @PathVariable String id) {
    writer.run(() -> meetings.removeBlock(actor(r), id));
  }
  @PostMapping("/plan") public Plan plan(HttpServletRequest r, @RequestBody PlanRequest body) {
    return meetings.plan(actor(r), body);
  }
  @GetMapping public List<Meeting> list(HttpServletRequest r, @RequestParam(defaultValue = "0") int offset,
      @RequestParam(defaultValue = "30") int limit) { return meetings.listMine(actor(r), offset, limit); }
  @PostMapping public Meeting create(HttpServletRequest r, @RequestBody Create body) {
    return writer.call(() -> meetings.create(actor(r), body));
  }
  @GetMapping("/{id}") public Meeting meeting(HttpServletRequest r, @PathVariable String id) { return meetings.read(actor(r), id); }
  @GetMapping("/task-source") public TaskSource taskSource(HttpServletRequest r, @RequestParam String taskId) {
    return meetings.taskSource(actor(r), taskId);
  }
  @PostMapping("/{id}/segments") public Meeting append(HttpServletRequest r, @PathVariable String id, @RequestBody Append body) {
    return meetings.append(actor(r), id, body);
  }
  @PostMapping("/{id}/speaker-bindings") public Meeting bindSpeaker(HttpServletRequest r, @PathVariable String id,
      @RequestBody SpeakerBinding body) {
    return meetings.bindSpeaker(actor(r),id,body);
  }
  @PostMapping("/{id}/highlights") public Meeting highlight(HttpServletRequest r, @PathVariable String id, @RequestBody Highlight input) {
    return meetings.highlight(actor(r), id, input);
  }
  @PostMapping("/{id}/insights") public Insights insights(HttpServletRequest r, @PathVariable String id) {
    return meetings.insights(actor(r), id);
  }
  @PostMapping("/{id}/minutes") public Meeting minutes(HttpServletRequest r, @PathVariable String id) {
    return meetings.minutes(actor(r), id);
  }
  @PostMapping("/{id}/confirm") public Meeting confirm(HttpServletRequest r, @PathVariable String id, @RequestBody Confirmation body) {
    return writer.call(() -> meetings.confirm(actor(r), id, body));
  }
  @ExceptionHandler(SmartMeetings.Missing.class)
  public ResponseEntity<Map<String,String>> missing() {
    return ResponseEntity.status(404).cacheControl(CacheControl.noStore()).body(Map.of("code","MEETING_NOT_FOUND","message","找不到可访问的会议"));
  }
  @ExceptionHandler(MeetingAnalyst.Unavailable.class)
  public ResponseEntity<Map<String,String>> model(MeetingAnalyst.Unavailable failure) {
    return ResponseEntity.status(503).cacheControl(CacheControl.noStore()).body(Map.of("code","MEETING_MODEL_UNAVAILABLE","message",failure.getMessage()));
  }
  @ExceptionHandler(ModelExecution.Blocked.class)
  public ResponseEntity<Map<String,String>> modelBlocked(ModelExecution.Blocked failure) {
    HttpStatus status = switch (failure.reason()) {
      case DAILY_QUOTA -> HttpStatus.TOO_MANY_REQUESTS;
      case NO_DEFAULT -> HttpStatus.SERVICE_UNAVAILABLE;
      case NOT_AUTHORIZED -> HttpStatus.FORBIDDEN;
    };
    return ResponseEntity.status(status).cacheControl(CacheControl.noStore())
        .body(Map.of("code","MEETING_" + failure.reason().name(),"message",failure.getMessage()));
  }
}
