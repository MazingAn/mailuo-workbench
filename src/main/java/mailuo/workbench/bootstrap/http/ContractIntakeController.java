package mailuo.workbench.bootstrap.http;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import mailuo.workbench.bootstrap.ops.WorkstationDirectoryWriter;
import mailuo.workbench.business.contracts.api.ContractIntake;
import mailuo.workbench.business.contracts.api.ContractIntake.AgentSource;
import mailuo.workbench.business.contracts.api.ContractIntake.Preview;
import mailuo.workbench.business.contracts.api.ContractIntake.Registration;
import mailuo.workbench.business.contracts.api.ContractIntake.Source;
import mailuo.workbench.business.contracts.api.ContractIntake.ExtractionSource;
import mailuo.workbench.business.contracts.api.ContractIntake.RetryPages;
import mailuo.workbench.business.contracts.api.ContractRecord;
import mailuo.workbench.business.contracts.application.ContractIntakeService;
import mailuo.workbench.business.contracts.application.ContractIntakeAgent;
import mailuo.workbench.business.contracts.application.ContractIntakeDrafts;
import mailuo.workbench.business.contracts.application.ContractTimeline;
import mailuo.workbench.business.contracts.port.out.ContractModel;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.Identity;
import org.springframework.http.MediaType;
import org.springframework.http.ContentDisposition;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.core.task.VirtualThreadTaskExecutor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.async.WebAsyncTask;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

@RestController
@RequestMapping("/api/v1/contracts/intake")
public final class ContractIntakeController {
  private final VirtualThreadTaskExecutor extractionTasks = new VirtualThreadTaskExecutor("mailuo-contract-job-");
  private final ContractIntakeService intake;
  private final Identity identity;
  private final WorkstationDirectoryWriter writer;
  private final JsonMapper json;
  private final ContractIntakeAgent agent;
  private final ContractIntakeDrafts drafts;

  public ContractIntakeController(ContractIntakeService intake, Identity identity, WorkstationDirectoryWriter writer, JsonMapper json) {
    this(intake, identity, writer, json, null, null);
  }

  public ContractIntakeController(ContractIntakeService intake, Identity identity, WorkstationDirectoryWriter writer, JsonMapper json,
      ContractIntakeAgent agent) {
    this(intake, identity, writer, json, agent, null);
  }

  @org.springframework.beans.factory.annotation.Autowired
  public ContractIntakeController(ContractIntakeService intake, Identity identity, WorkstationDirectoryWriter writer, JsonMapper json,
      ContractIntakeAgent agent, ContractIntakeDrafts drafts) {
    this.intake = intake;
    this.identity = identity;
    this.writer = writer;
    this.json = json;
    this.agent = agent;
    this.drafts = drafts;
  }

  @PostMapping(path = "/working-drafts", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
  public ContractIntakeDrafts.View uploadDraft(HttpServletRequest request) throws IOException {
    var current = actor(request);
    var stream = new DataInputStream(request.getInputStream());
    return drafts.upload(current, metadata(stream, ContractIntakeDrafts.Upload.class), stream);
  }

  @PostMapping(path = "/working-drafts", consumes = MediaType.APPLICATION_JSON_VALUE)
  public ContractIntakeDrafts.View createWorkingDraft(HttpServletRequest request) {
    return writer.call(() -> drafts.create(actor(request)));
  }

  @PostMapping(path = "/working-drafts/{id}/original", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
  public ContractIntakeDrafts.View attachWorkingOriginal(@PathVariable UUID id, HttpServletRequest request) throws IOException {
    var current = actor(request);
    var stream = new DataInputStream(request.getInputStream());
    return drafts.attachOriginal(current, id, metadata(stream, ContractIntakeDrafts.Attach.class), stream);
  }

  @GetMapping("/working-drafts")
  public java.util.List<mailuo.workbench.business.contracts.port.out.ContractIntakeDraftStore.Summary> workingDrafts(
      @RequestParam(defaultValue = "false") boolean includeRegistered, @RequestParam(defaultValue = "0") int offset,
      HttpServletRequest request) {
    return drafts.recent(actor(request), includeRegistered, offset);
  }

  @GetMapping("/working-drafts/{id}")
  public ContractIntakeDrafts.View workingDraft(@PathVariable UUID id, HttpServletRequest request) {
    return drafts.get(actor(request), id).forReviewOn(agent.businessDate());
  }

  @GetMapping("/working-drafts/{id}/original")
  public void openWorkingOriginal(@PathVariable UUID id, HttpServletRequest request, HttpServletResponse response)
      throws IOException {
    var file = drafts.openOriginal(actor(request), id);
    try (var stream = file.stream()) {
      String name = file.filename().toLowerCase(Locale.ROOT);
      response.setContentType(name.endsWith(".pdf") ? MediaType.APPLICATION_PDF_VALUE : name.endsWith(".docx")
          ? "application/vnd.openxmlformats-officedocument.wordprocessingml.document" : MediaType.TEXT_PLAIN_VALUE);
      response.setContentLengthLong(file.size());
      response.setHeader("X-Content-Type-Options", "nosniff");
      response.setHeader("Cache-Control", "no-store");
      response.setHeader("Content-Disposition",
          ContentDisposition.attachment().filename(file.filename(), StandardCharsets.UTF_8).build().toString());
      stream.transferTo(response.getOutputStream());
    }
  }

  @PutMapping("/working-drafts/{id}")
  public ContractIntakeDrafts.View saveWorkingDraft(@PathVariable UUID id, @RequestBody ContractIntakeDrafts.Save input,
      HttpServletRequest request) {
    return writer.call(() -> drafts.save(actor(request), id, input));
  }

  @PostMapping("/working-drafts/{id}/read")
  public WebAsyncTask<Void> readWorkingDraft(@PathVariable UUID id, @RequestBody ContractIntake.AgentTurn input,
      HttpServletRequest request, HttpServletResponse response) {
    var current = actor(request);
    var reference = agent.businessDate();
    return dispatchExtraction(response, () -> {
      var report = progress(response);
      var source = drafts.read(current, id, report);
      writeLocalDraft(actor(request), null, source, reference, response);
      return null;
    });
  }

  @PostMapping("/working-drafts/{id}/register")
  public ContractRecord registerWorkingDraft(@PathVariable UUID id, @RequestBody ContractIntakeDrafts.Register input,
      HttpServletRequest request) {
    return writer.call(() -> drafts.register(actor(request), id, input));
  }

  @PostMapping("/working-drafts/{id}/harness/connection")
  public ResponseEntity<ContractModel.DesktopConnection> draftModelConnection(@PathVariable UUID id,
      HttpServletRequest request) {
    var current = actor(request);
    if (drafts.get(current, id).registered() != null) throw new IllegalStateException("合同已登记，请从台账跟进");
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(agent.directConversation(current));
  }

  @PostMapping(path = "/preview", consumes = MediaType.APPLICATION_JSON_VALUE)
  public Preview preview(@RequestBody Source input, HttpServletRequest request) {
    return intake.preview(actor(request), input);
  }

  @PostMapping(path = "/agent-source", consumes = MediaType.APPLICATION_JSON_VALUE)
  public AgentSource agentSource(@RequestBody Source input, HttpServletRequest request) {
    return intake.agentSource(actor(request), input);
  }

  @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
  public ContractRecord record(@RequestBody Registration input, HttpServletRequest request) {
    return writer.call(() -> intake.record(actor(request), input));
  }

  @PostMapping(path = "/preview", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
  public Preview previewFile(HttpServletRequest request) throws IOException {
    var actor = actor(request);
    var stream = new DataInputStream(request.getInputStream());
    return intake.preview(actor, metadata(stream, Source.class), stream);
  }

  @PostMapping(path = "/agent-source", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
  public AgentSource agentSourceFile(HttpServletRequest request) throws IOException {
    var actor = actor(request);
    var stream = new DataInputStream(request.getInputStream());
    return intake.agentSource(actor, metadata(stream, Source.class), stream);
  }

  @PostMapping(consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
  public ContractRecord recordFile(HttpServletRequest request) throws IOException {
    var actor = actor(request);
    var stream = new DataInputStream(request.getInputStream());
    var pending = intake.prepare(actor, metadata(stream, Registration.class), stream);
    return writer.call(() -> intake.record(actor(request), pending));
  }

  @PostMapping(path = "/extractions", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
  public WebAsyncTask<Void> extractFile(HttpServletRequest request, HttpServletResponse response) throws IOException {
    var actor = actor(request);
    var stream = new DataInputStream(request.getInputStream());
    var input = metadata(stream, ExtractionSource.class);
    var reference = agent == null ? null : agent.businessDate();
    return dispatchExtraction(response, () -> {
      boolean useAgent = agent != null && input.instruction() != null;
      var result = intake.extractWithProgress(actor, new Source(input.customerId(), input.filename(), null),
          stream, useAgent || input.includeText(), useAgent, progress -> event(response, Map.of("type", "progress", "progress", progress)));
      if (useAgent) {
        String customerId = input.customerId() == null || input.customerId().isBlank() ? null : input.customerId();
        writeLocalDraft(actor(request), customerId, result, reference, response);
      } else event(response, Map.of("type", "result", "result", result));
      return null;
    });
  }

  private void writeLocalDraft(Actor actor, String customerId, ContractIntake.ExtractionResult source, LocalDate reference,
      HttpServletResponse response) {
    intake.requireIntakeSession(actor, customerId);
    var suggestion = agent.startLocal(actor, customerId, source, reference);
    var parties = intake.identifyCustomer(actor, customerId, source.source(), suggestion.preview());
    event(response, Map.of("type", "result", "result", linked(suggestion, parties)));
  }

  @PostMapping(path = "/extractions/{id}/retry", consumes = MediaType.APPLICATION_JSON_VALUE)
  public WebAsyncTask<Void> retryPages(@PathVariable UUID id, HttpServletRequest request, HttpServletResponse response) throws IOException {
    var actor = actor(request);
    byte[] data = request.getInputStream().readNBytes(ContractIntake.MAX_METADATA_BYTES + 1);
    if (data.length > ContractIntake.MAX_METADATA_BYTES) throw new IllegalArgumentException("重试页码请求过长");
    RetryPages input;
    try {
      input = json.readValue(data, RetryPages.class);
    } catch (JacksonException invalid) {
      throw new IllegalArgumentException("重试页码请求无效");
    }
    if (input == null) throw new IllegalArgumentException("请选择要重试的页面");
    return dispatchExtraction(response, () -> {
      String customerId = agent != null && input.instruction() != null ? agent.sessionCustomer(actor, id) : null;
      if (agent != null && input.instruction() != null) intake.requireIntakeSession(actor, customerId);
      var result = intake.retryPages(actor, id, input.pages(), input.includeText(),
          progress -> event(response, Map.of("type", "progress", "progress", progress)));
      if (agent == null || input.instruction() == null) {
        event(response, Map.of("type", "result", "result", result));
        return null;
      }
      var context = intake.extractionSnapshot(actor, id, result);
      var draft = agent.saveLocalResult(actor, context);
      var parties = intake.identifyCustomer(actor, customerId, context.source(), draft.preview());
      event(response, Map.of("type", "result", "result", linked(draft, parties)));
      return null;
    });
  }

  @PostMapping("/extractions/{id}/turns")
  public WebAsyncTask<Void> refine(@PathVariable UUID id, @RequestBody ContractIntake.AgentTurn input,
      HttpServletRequest request, HttpServletResponse response) {
    var actor = actor(request);
    var currentCustomer = agent.sessionCustomer(actor, id);
    intake.requireIntakeSession(actor, currentCustomer);
    var source = agent.context(actor, id);
    return dispatchExtraction(response, () -> {
      var result = agent.saveLocalResult(actor, source);
      var parties = intake.identifyCustomer(actor, currentCustomer, source.source(), result.preview());
      event(response, Map.of("type", "result", "result", linked(result, parties)));
      return null;
    });
  }

  @GetMapping("/extractions/{id}/harness")
  public ContractIntake.HarnessWork harnessWork(@PathVariable UUID id, HttpServletRequest request) {
    var current = actor(request);
    intake.requireIntakeSession(current, agent.sessionCustomer(current, id));
    return agent.harnessWork(current, id);
  }

  @GetMapping("/extractions/{id}/pages/{page}/geometry")
  public ResponseEntity<ContractIntake.OcrPage> ocrGeometry(@PathVariable UUID id, @PathVariable int page,
      HttpServletRequest request) {
    var current = actor(request);
    intake.requireIntakeSession(current, agent.sessionCustomer(current, id));
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(agent.ocrPage(current, id, page));
  }

  public record GeometryRequest(UUID extractionId) {}
  @PostMapping("/working-drafts/{id}/pages/{page}/geometry")
  public WebAsyncTask<ResponseEntity<ContractIntake.OcrPage>> rebuildOcrGeometry(@PathVariable UUID id,
      @PathVariable int page, @RequestBody GeometryRequest input, HttpServletRequest request) {
    if (input.extractionId() == null || page < 1) throw new IllegalArgumentException("原文定位信息无效");
    var current = actor(request);
    intake.requireIntakeSession(current, agent.sessionCustomer(current, input.extractionId()));
    return new WebAsyncTask<>(0L, extractionTasks, () -> {
      var result = drafts.rebuildGeometry(current, id, input.extractionId(), page);
      if (result != null) {
        intake.requireIntakeSession(current, agent.sessionCustomer(current, input.extractionId()));
        agent.saveOcrPage(current, input.extractionId(), result);
      }
      return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
    });
  }

  @PostMapping("/extractions/{id}/harness/batches/{index}")
  public ContractIntake.HarnessReply completeHarnessBatch(@PathVariable UUID id, @PathVariable int index,
      @RequestBody ContractIntake.HarnessRequest input, HttpServletRequest request) {
    var current = actor(request);
    intake.requireIntakeSession(current, agent.sessionCustomer(current, id));
    return agent.completeHarnessBatch(current, id, index, input);
  }

  @PostMapping("/extractions/{id}/harness/result")
  public ContractIntake.AgentResult finishHarness(@PathVariable UUID id, @RequestBody ContractIntake.HarnessResult input,
      HttpServletRequest request) {
    var current = actor(request);
    var customer = agent.sessionCustomer(current, id);
    intake.requireIntakeSession(current, customer);
    var result = agent.finishHarness(current, id, input);
    var source = agent.context(current, id).source();
    return linked(result, intake.identifyCustomer(current, customer, source, result.preview()));
  }

  @PostMapping("/extractions/{id}/harness/direct")
  public ResponseEntity<ContractIntakeAgent.DirectWork> directHarnessWork(@PathVariable UUID id, HttpServletRequest request) {
    var current = actor(request);
    intake.requireIntakeSession(current, agent.sessionCustomer(current, id));
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(agent.directWork(current, id));
  }

  @PostMapping("/extractions/{id}/harness/direct/result")
  public ContractIntake.AgentResult finishDirectHarness(@PathVariable UUID id,
      @RequestBody ContractIntake.DirectHarnessResult input, HttpServletRequest request) {
    var current = actor(request);
    var customer = agent.sessionCustomer(current, id);
    intake.requireIntakeSession(current, customer);
    var result = agent.finishDirect(current, id, input);
    return linked(result, intake.identifyCustomer(current, customer, agent.context(current, id).source(), result.preview()));
  }

  @PostMapping("/extractions/{id}/customer")
  public ContractIntake.CustomerLink associate(@PathVariable UUID id, @RequestBody ContractIntake.CustomerSelection input,
      HttpServletRequest request) {
    var actor = actor(request);
    intake.requireIntakeSession(actor, agent.sessionCustomer(actor, id));
    var customer = intake.linkCustomer(actor, input.customerId());
    agent.associate(actor, id, customer.id());
    return customer;
  }

  private java.util.function.Consumer<ContractIntake.ExtractionProgress> progress(HttpServletResponse response) {
    return progress -> event(response, Map.of("type", "progress", "progress", progress));
  }

  private static ContractIntake.AgentResult linked(ContractIntake.AgentResult result, ContractIntake.Parties parties) {
    return new ContractIntake.AgentResult(result.preview(), result.engine(), result.modelName(), result.retryId(),
        result.progress(), parties, result.answer(), result.referenceOn(), result.directBatches());
  }

  @GetMapping("/agent-sessions/{id}")
  public ContractIntake.Session agentHistory(@PathVariable UUID id, HttpServletRequest request) {
    var actor = actor(request);
    intake.requireIntakeSession(actor, agent.sessionCustomer(actor, id));
    return agent.history(actor, id);
  }

  @PostMapping("/schedule")
  public ContractIntake.Schedule schedule(@RequestBody ContractIntake.Schedule input, HttpServletRequest request) {
    actor(request);
    return ContractTimeline.calculate(input);
  }

  private WebAsyncTask<Void> dispatchExtraction(HttpServletResponse response, java.util.concurrent.Callable<Void> task) {
    return new WebAsyncTask<>(0L, extractionTasks, () -> {
      try {
        return task.call();
      } catch (IllegalStateException unavailable) {
        if (!response.isCommitted()) throw unavailable;
        event(response, Map.of("type", "error", "message", unavailable.getMessage()));
        return null;
      }
    });
  }

  @DeleteMapping("/extractions/{id}")
  public void discardExtraction(@PathVariable UUID id, HttpServletRequest request) throws IOException {
    intake.discardExtraction(actor(request), id);
  }

  private void event(HttpServletResponse response, Map<String, ?> message) {
    if (!response.isCommitted()) {
      response.setContentType("application/x-ndjson;charset=UTF-8");
      response.setHeader("X-Accel-Buffering", "no");
    }
    try {
      var output = response.getOutputStream();
      output.write(json.writeValueAsBytes(message));
      output.write('\n');
      response.flushBuffer();
    } catch (IOException disconnected) {
      throw new UncheckedIOException(disconnected);
    }
  }

  // 文件请求的前四字节是大端 JSON 长度，其后是 JSON 元数据和原件字节流。
  private <T> T metadata(DataInputStream stream, Class<T> type) throws IOException {
    byte[] length = stream.readNBytes(Integer.BYTES);
    if (length.length != Integer.BYTES) throw new IllegalArgumentException("合同上传缺少元数据");
    int size = java.nio.ByteBuffer.wrap(length).getInt();
    if (size <= 0 || size > ContractIntake.MAX_METADATA_BYTES)
      throw new IllegalArgumentException("合同上传元数据长度无效");
    byte[] payload = stream.readNBytes(size);
    if (payload.length != size) throw new IllegalArgumentException("合同上传元数据不完整");
    try {
      var value = json.readValue(payload, type);
      if (value != null) return value;
    } catch (JacksonException invalid) {
      throw new IllegalArgumentException("合同上传元数据无效");
    }
    throw new IllegalArgumentException("合同上传缺少元数据");
  }

  private Actor actor(HttpServletRequest request) {
    return identity.currentActor(BearerSessionToken.from(request.getHeader("Authorization")));
  }
}
