package mailuo.workbench.bootstrap.http;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import mailuo.workbench.bootstrap.ops.StandingSops;
import mailuo.workbench.bootstrap.ops.SopRunInputs;
import mailuo.workbench.bootstrap.ops.WorkstationDirectoryWriter;
import mailuo.workbench.platform.directory.api.DirectoryQuery.StandingSop;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.Identity;
import tools.jackson.databind.JsonNode;
import mailuo.workbench.platform.identity.application.AccessControl;
import mailuo.workbench.platform.submission.api.ManualFiles;
import mailuo.workbench.platform.workflow.api.SopInputHandler.Upload;
import mailuo.workbench.platform.workflow.api.*;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1")
public final class SopController {
  private final Identity identity;
  private final AccessControl access;
  private final Workflows workflows;
  private final SopDefinitions definitions;
  private final ManualFiles files;
  private final StandingSops standingSops;
  private final WorkstationDirectoryWriter directoryWriter;
  private final SopRunInputs inputs;

  public SopController(Identity identity, AccessControl access, Workflows workflows,
      SopDefinitions definitions, ManualFiles files, StandingSops standingSops, WorkstationDirectoryWriter directoryWriter,
      SopRunInputs inputs) {
    this.identity = identity;
    this.access = access;
    this.workflows = workflows;
    this.definitions = definitions;
    this.files = files;
    this.standingSops = standingSops;
    this.directoryWriter = directoryWriter;
    this.inputs = inputs;
  }

  private Actor employee(HttpServletRequest request) {
    return identity.currentActor(BearerSessionToken.from(request.getHeader("Authorization")));
  }

  @GetMapping("/work-units")
  public List<Workflows.UnitInfo> units(HttpServletRequest request) {
    employee(request);
    return workflows.units();
  }

  @GetMapping("/sops")
  public List<SopDefinition> definitions(HttpServletRequest request) {
    employee(request);
    return definitions.all();
  }

  public record Composition(String name, List<SopDefinition.Step> steps) {}

  @PutMapping("/sops/{id}/versions/{version}")
  public SopDefinition publish(@PathVariable String id, @PathVariable int version,
      @RequestBody Composition body, HttpServletRequest request) {
    access.require(employee(request), "sops.manage", null, null);
    var definition = new SopDefinition(id, version, body.name(), body.steps());
    inputs.require(workflows.inputOf(definition));
    definitions.register(definition);
    return definition;
  }

  @PostMapping(path = "/sops/{id}/versions/{version}/runs",
      consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
  public Object submit(@PathVariable String id, @PathVariable int version, @RequestParam String filename,
      @RequestHeader("Idempotency-Key") String key, HttpServletRequest request) throws IOException {
    return executeFile(directAdmission(request, id, version), key, filename, request);
  }

  private Object executeFile(SopRunInputs.Admission admission, String key, String filename,
      HttpServletRequest request) throws IOException {
    var values = request.getParameterValues("label");
    var upload = new Upload(key, filename, request.getInputStream(), values == null ? List.of() : List.of(values));
    return workflows.execute(admission.definition(), admission.actor(), admission.readFile(upload));
  }

  private SopDefinition published(String id, int version) {
    return definitions.find(id, version)
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "SOP 版本不存在"));
  }

  private SopRunInputs.Admission directAdmission(HttpServletRequest request, String id, int version) {
    var actor = employee(request);
    var definition = published(id, version);
    return inputs.admit(definition, workflows.inputOf(definition), actor, null);
  }

  private SopRunInputs.Admission standingAdmission(HttpServletRequest request, String positionId, String sopId, int version) {
    return standingSops.currentDefinition(employee(request), positionId, new StandingSop(sopId, version))
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "该常驻办理入口已失效"));
  }

  @PostMapping(path = "/me/standing-tasks/runs", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
  public Object submitStanding(@RequestParam String positionId, @RequestParam String sopId,
      @RequestParam int version, @RequestParam String filename, @RequestHeader("Idempotency-Key") String key,
      HttpServletRequest request) throws IOException {
    var admission = directoryWriter.call(() -> standingAdmission(request, positionId, sopId, version));
    return executeFile(admission, key, filename, request);
  }

  @PostMapping(path = "/sops/{id}/versions/{version}/runs", consumes = MediaType.APPLICATION_JSON_VALUE)
  public Object createTask(@PathVariable String id, @PathVariable int version, @RequestBody JsonNode body,
      HttpServletRequest request) {
    return directoryWriter.call(() -> executeJson(directAdmission(request, id, version), body));
  }

  @PostMapping(path = "/me/standing-tasks/runs", consumes = MediaType.APPLICATION_JSON_VALUE)
  public Object createStandingTask(@RequestParam String positionId, @RequestParam String sopId,
      @RequestParam int version, @RequestBody JsonNode body, HttpServletRequest request) {
    return directoryWriter.call(() -> executeJson(standingAdmission(request, positionId, sopId, version), body));
  }

  private Object executeJson(SopRunInputs.Admission admission, JsonNode body) {
    try {
      return workflows.execute(admission.definition(), admission.actor(), admission.readJson(body));
    } catch (IOException failure) {
      throw new UncheckedIOException(failure);
    }
  }

  @GetMapping("/file-receipts/{id}")
  public ManualFiles.FileReceipt receipt(@PathVariable String id, HttpServletRequest request) {
    return files.receipt(employee(request), id);
  }

  @GetMapping("/file-receipts/{id}/content")
  public void content(@PathVariable String id, HttpServletRequest request,
      HttpServletResponse response) throws IOException {
    Actor actor = employee(request);
    var receipt = files.receipt(actor, id);
    try (var file = files.open(actor, receipt.fileId())) {
      response.setContentType(MediaType.APPLICATION_OCTET_STREAM_VALUE);
      response.setContentLengthLong(receipt.size());
      response.setHeader("X-Content-Type-Options", "nosniff");
      response.setHeader("Content-Disposition", ContentDisposition.attachment()
          .filename(receipt.fileName(), StandardCharsets.UTF_8).build().toString());
      file.stream().transferTo(response.getOutputStream());
    }
  }
}
