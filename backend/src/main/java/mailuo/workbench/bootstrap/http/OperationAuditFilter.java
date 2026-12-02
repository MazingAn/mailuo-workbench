package mailuo.workbench.bootstrap.http;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import mailuo.workbench.bootstrap.ops.DirectoryAdminOperations;
import mailuo.workbench.platform.audit.port.out.OperationAuditStore;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import mailuo.workbench.platform.identity.api.InvalidSessionException;
import mailuo.workbench.platform.identity.application.SessionAuthenticator;
import mailuo.workbench.platform.persistence.api.RelationalDatabase;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingResponseWrapper;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 先持久记录操作意图，执行后记结果。崩溃留下 STARTED，供运维核对 Mongo 与 SQL 的执行边界。 */
public final class OperationAuditFilter extends OncePerRequestFilter {
  private final OperationAuditStore audit;
  private final SessionAuthenticator identity;
  private final DirectoryAdminOperations directory;
  private final mailuo.workbench.bootstrap.ops.WorkstationDirectoryWriter writer;
  private final mailuo.workbench.platform.directory.port.out.ReferenceStore references;
  private final RelationalDatabase relational;
  private final mailuo.workbench.platform.directory.application.EmployeeFields fields;
  private final mailuo.workbench.platform.task.adapter.out.mongo.MongoWorkTasks tasks;
  private final JsonMapper json = JsonMapper.builder().build();
  private static final Set<String> SECRET_KEYS =
      Set.of(
          "password",
          "apiKey",
          "token",
          "accessToken",
          "tokenHash",
          "secret",
          "authorization",
          "prompt",
          "messages");

  public OperationAuditFilter(
      OperationAuditStore audit,
      SessionAuthenticator identity,
      DirectoryAdminOperations directory,
      RelationalDatabase relational,
      mailuo.workbench.platform.directory.application.EmployeeFields fields,
      mailuo.workbench.platform.task.adapter.out.mongo.MongoWorkTasks tasks,
      mailuo.workbench.bootstrap.ops.WorkstationDirectoryWriter writer,
      mailuo.workbench.platform.directory.port.out.ReferenceStore references) {
    this.audit = audit;
    this.identity = identity;
    this.directory = directory;
    this.relational = relational;
    this.fields = fields;
    this.tasks = tasks;
    this.writer = writer;
    this.references = references;
  }

  @Override
  protected boolean shouldNotFilter(HttpServletRequest request) {
    String path = request.getRequestURI();
    return !path.startsWith("/api/v1/");
  }

  private String actor(HttpServletRequest request) {
    try {
      return identity
          .currentActor(BearerSessionToken.from(request.getHeader("Authorization")))
          .employeeId();
    } catch (InvalidSessionException e) {
      return null;
    }
  }

  private Object safe(JsonNode node) {
    if (node == null || node.isNull()) return null;
    if (node.isObject()) {
      var result = new LinkedHashMap<String, Object>();
      node.properties()
          .forEach(
              e -> {
                String key = e.getKey();
                if (!SECRET_KEYS.contains(key)
                    && !key.toLowerCase(Locale.ROOT)
                        .matches(".*(password|token|secret|api.?key|credential).*"))
                  result.put(
                      key,
                      key.equals("username") && e.getValue().isTextual()
                          ? e.getValue().asText().strip().toLowerCase(Locale.ROOT)
                          : safe(e.getValue()));
              });
      return result;
    }
    if (node.isArray()) {
      var result = new ArrayList<Object>();
      for (var value : node) result.add(safe(value));
      return result;
    }
    return node.isTextual() ? node.asText() : json.convertValue(node, Object.class);
  }

  private String snapshot(String path, String object) {
    if (object == null) return null;
    if (path.contains("/reference/customers") || path.startsWith("/api/v1/admin/crm/")) return null;
    if (path.contains("/reference/classifications"))
      return json.writeValueAsString(
          references.classifications().stream()
              .filter(c -> c.id().equals(object))
              .findFirst()
              .orElse(null));
    if (path.startsWith("/api/v1/tasks/"))
      return json.writeValueAsString(tasks.find(object).orElse(null));
    if (!path.startsWith("/api/v1/admin/")) return null;
    String table = null, column = "id";
    if (path.contains("/access/roles")) table = "auth_roles";
    if (path.contains("/access/grants")) {
      table = "auth_grants";
      column = path.endsWith("/revoke") ? "id::text" : "person_id";
    }
    if (path.contains("/models/allowances")) {
      table = "model_allowances";
      column = "person_id";
    } else if (path.contains("/models/save")) table = "model_routes";
    if (table != null) {
      final String sql =
          "select coalesce(jsonb_agg(to_jsonb(t) - 'api_key'), '[]'::jsonb)::text from "
              + table
              + " t where "
              + column
              + "=?";
      return relational.transaction(
          c -> {
            try (var q = c.prepareStatement(sql)) {
              q.setString(1, object);
              try (var rs = q.executeQuery()) {
                rs.next();
                return rs.getString(1);
              }
            }
          });
    }
    var all = directory.snapshot();
    Object value = null;
    if (path.contains("/people") || path.contains("/accounts") || path.contains("/appointments")) {
      value = all.people().stream().filter(p -> p.id().equals(object)).findFirst().orElse(null);
      return json.writeValueAsString(
          Map.of(
              "person",
              value == null ? Map.of() : value,
              "customFields",
              value == null ? Map.of() : fields.values(object),
              "appointments",
              all.appointments().stream().filter(a -> a.personId().equals(object)).toList()));
    }
    if (path.contains("/organizations"))
      value =
          all.organizations().stream().filter(o -> o.id().equals(object)).findFirst().orElse(null);
    if (path.contains("/positions"))
      value = all.positions().stream().filter(p -> p.id().equals(object)).findFirst().orElse(null);
    return json.writeValueAsString(value);
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest raw, HttpServletResponse response, FilterChain chain)
      throws IOException, ServletException {
    String path = raw.getRequestURI();
    boolean serialized =
        raw.getMethod().equals("POST") && !speechPreviewPath(path)
            && (path.startsWith("/api/v1/admin/") || path.startsWith("/api/v1/tasks/"));
    if (!serialized) {
      doAudited(raw, response, chain);
      return;
    }
    var failure = new java.util.concurrent.atomic.AtomicReference<Exception>();
    writer.run(
        () -> {
          try {
            doAudited(raw, response, chain);
          } catch (IOException | ServletException exception) {
            failure.set(exception);
          }
        });
    if (failure.get() instanceof IOException io) throw io;
    if (failure.get() instanceof ServletException servlet) throw servlet;
  }

  private void doAudited(HttpServletRequest raw, HttpServletResponse response, FilterChain chain)
      throws IOException, ServletException {
    String path = raw.getRequestURI();
    boolean contractIntake = raw.getMethod().equals("POST") && (path.equals("/api/v1/contracts/intake")
        || path.equals("/api/v1/contracts/intake/preview") || path.equals("/api/v1/contracts/intake/agent-source"));
    boolean contractDraft = path.equals("/api/v1/contracts/intake/working-drafts")
        || path.startsWith("/api/v1/contracts/intake/working-drafts/");
    // 原件直接交给文件库。操作审计只记录主体、路径、时间与结果。
    boolean sopRun = path.equals("/api/v1/me/standing-tasks/runs")
        || (path.startsWith("/api/v1/sops/") && path.endsWith("/runs"));
    boolean contractOriginal = path.startsWith("/api/v1/contracts/") && path.endsWith("/original");
    boolean fileUpload = (sopRun || contractOriginal || contractIntake || contractDraft) && raw.getContentType() != null
        && raw.getContentType().split(";", 2)[0].trim().equalsIgnoreCase("application/octet-stream");
    boolean fileRead = (path.startsWith("/api/v1/file-receipts/") && path.endsWith("/content"))
        || (contractOriginal && (raw.getMethod().equals("GET") || raw.getMethod().equals("HEAD")));
    boolean extractionStream = raw.getMethod().equals("POST")
        && (path.equals("/api/v1/contracts/intake/extractions")
            || contractDraft && path.endsWith("/read")
            || path.startsWith("/api/v1/contracts/intake/extractions/")
                && (path.endsWith("/retry") || path.endsWith("/turns") || path.endsWith("/customer")));
    boolean harnessExchange = path.startsWith("/api/v1/contracts/intake/extractions/") && path.contains("/harness")
        || contractDraft && path.endsWith("/harness/connection");
    boolean projectContent = path.equals("/api/v1/projects") || path.startsWith("/api/v1/projects/")
        || path.startsWith("/api/v1/agent/conversation-organization")
        || path.startsWith("/api/v1/agent/resources") || path.equals("/api/v1/agent/attachments/preview");
    if (fileRead || extractionStream || harnessExchange || projectContent) {
      auditContentStream(raw, response, chain);
      return;
    }
    boolean meetingTranscription = path.startsWith("/api/v1/meetings/")
        && path.substring("/api/v1/meetings/".length()).matches("[^/]+/transcribe");
    boolean genericSpeech = path.equals("/api/v1/speech") || path.equals("/api/v1/speech/proofread")
        || path.equals("/api/v1/speech/stream") || speechPreviewPath(path)
        || contractDraft && path.endsWith("/speech") || meetingTranscription;
    boolean officeRequest = path.equals("/api/v1/sops/employee.office-request/versions/1/runs")
        || path.startsWith("/api/v1/agent/conversations/") && path.endsWith("/office-request/confirm")
        || path.equals("/api/v1/me/standing-tasks/runs") && "employee.office-request".equals(raw.getParameter("sopId"));
    int bodyLimit = officeRequest ? 5_650_000 : contractIntake
        ? mailuo.workbench.business.contracts.api.ContractIntake.MAX_LEGACY_JSON_BYTES : genericSpeech ? 2_100_000 : 1048576;
    byte[] body = fileUpload ? new byte[0] : raw.getInputStream().readNBytes(bodyLimit + 1);
    if (body.length > bodyLimit) {
      response.sendError(413);
      return;
    }
    HttpServletRequest request = fileUpload ? raw : new BodyRequest(raw, body);
    // Inference completes through an async dispatch. Caching and copying the response here
    // would deliver an empty 200 before the WAV/transcript exists.
    if (genericSpeech || path.startsWith("/api/v1/model/") && path.endsWith("/completions")
        || path.equals("/api/v1/admin/models/company-usage")) {
      auditContentStream(request, response, chain);
      return;
    }
    var wrapped = new ContentCachingResponseWrapper(response);
    UUID id = UUID.randomUUID();
    response.setHeader("X-Request-Id", id.toString());
    response.setHeader("Cache-Control", "no-store");
    JsonNode data = null;
    // 私人对话内容由本人会话隔离，审计只记录访问元数据。
    boolean privateConversation = officeRequest || path.equals("/api/v1/agent/conversations")
        || path.startsWith("/api/v1/agent/conversations/") || genericSpeech
        || path.equals("/api/v1/meetings") || path.startsWith("/api/v1/meetings/");
    try {
      if (!privateConversation && !contractIntake && !contractDraft && body.length > 0 && raw.getContentType() != null
          && raw.getContentType().toLowerCase(Locale.ROOT).contains("json")) {
        data = json.readTree(body);
      }
    } catch (RuntimeException ignored) {
    }
    String object = null;
    if (data != null)
      for (String key : List.of("personId", "id", "positionId", "key", "username", "model"))
        if (data.has(key) && data.get(key).isTextual()) {
          object = data.get(key).asText();
          break;
        }
    if (path.equals("/api/v1/admin/content-labels")) {
      object = raw.getParameter("subjectId");
      var assignment = json.createObjectNode();
      assignment.put("subjectType", raw.getParameter("subjectType"));
      if (data != null && data.has("version")) assignment.set("version", data.get("version"));
      if (data != null && data.has("labels")) assignment.set("labels", data.get("labels"));
      data = assignment;
    }
    if (object != null && object.length() > 256) object = null;
    if (sopRun && data != null && (data.has("requestKey") || data.has("goal") || data.has("annotation")
        || data.has("attachments") || data.has("nextAgent") || data.has("prompt"))) {
      // 目标、批注、附件和提示词随事项保存在审批域。
      data = json.createObjectNode();
    } else if (data != null && (sopRun || path.startsWith("/api/v1/crm/") || path.startsWith("/api/v1/contracts")
        || path.startsWith("/api/v1/admin/crm/") || path.equals("/api/v1/admin/reference/customers"))) {
      // 业务联系资料、合同名称和人员扩展字段留在各自的权限域。
      var identifiers = json.createObjectNode();
      for (var key : List.of("id", "organizationId", "customerId", "ownerId", "sopId", "version", "capabilities"))
        if (data.has(key)) identifiers.set(key, data.get(key));
      data = identifiers;
    }
    if (path.startsWith("/api/v1/approvals/") && path.endsWith("/decision") && data != null) {
      var decision = json.createObjectNode();
      if (data.has("decision")) decision.set("decision", data.get("decision"));
      data = decision;
    }
    String actor = null;
    if (pathSensitive(raw.getRequestURI()) && data != null) {
      var safe = json.createObjectNode();
      if (data.has("personId")) safe.set("personId", data.get("personId"));
      data = safe;
    }
    String before = null;
    boolean mutation = request.getMethod().equals("POST");
    try {
      actor = actor(request);
      if (mutation) before = snapshot(path, object);
      audit.start(
          id,
          actor,
          request.getMethod(),
          path,
          object,
          before,
          json.writeValueAsString(safe(data)),
          request.getRemoteAddr());
      if (path.equals("/api/v1/auth/login")
          && data != null
          && audit.loginLimited(request.getRemoteAddr(), data.path("username").asText())) {
        audit.finish(id, null, 429, null);
        response.setStatus(429);
        response.setHeader("Retry-After", "900");
        response.setContentType("application/json;charset=UTF-8");
        response
            .getWriter()
            .write("{\"code\":\"LOGIN_RATE_LIMIT\",\"message\":\"登录失败次数过多，请稍后重试\"}");
        return;
      }
      try {
        chain.doFilter(request, wrapped);
      } catch (Exception failure) {
        wrapped.resetBuffer();
        wrapped.setStatus(500);
        wrapped.setContentType("application/json");
        wrapped
            .getWriter()
            .write("{\"code\":\"INTERNAL_ERROR\",\"message\":\"操作未能完成，请凭请求编号核对结果\"}");
        logger.error("Workstation request failed " + id, failure);
      }
      String authenticated = (String) request.getAttribute("authenticated.actor");
      audit.finish(
          id,
          authenticated == null ? actor : authenticated,
          wrapped.getStatus(),
          mutation ? snapshot(path, object) : null);
      wrapped.copyBodyToResponse();
    } catch (RelationalDatabase.Unavailable failure) {
      response.resetBuffer();
      response.setStatus(503);
      response.setContentType("application/json;charset=UTF-8");
      response
          .getWriter()
          .write("{\"code\":\"AUDIT_UNAVAILABLE\",\"message\":\"审计库不可用，请凭请求编号核对操作结果\"}");
    }
  }

  private static boolean pathSensitive(String path) {
    return path.contains("/assessments/");
  }
  private static boolean speechPreviewPath(String path) {
    return path.equals("/api/v1/admin/speech/preview") || path.equals("/api/v1/admin/speech/preview/cancel");
  }

  private void auditContentStream(HttpServletRequest request, HttpServletResponse response,
      FilterChain chain) throws IOException, ServletException {
    UUID id = UUID.randomUUID();
    request.setAttribute("mailuo.contentStreamId", id);
    response.setHeader("X-Request-Id", id.toString());
    response.setHeader("Cache-Control", "no-store");
    try {
      String employee = actor(request);
      audit.start(id, employee, request.getMethod(), request.getRequestURI(), null, null,
          null, request.getRemoteAddr());
      int result = 500;
      try {
        chain.doFilter(request, response);
        result = response.getStatus();
      } finally {
        if (request.isAsyncStarted()) finishAsync(request, response, id, employee);
        else audit.finish(id, employee, result, null);
      }
    } catch (RelationalDatabase.Unavailable failure) {
      if (response.isCommitted()) throw failure;
      response.resetBuffer();
      response.sendError(503, "操作审计暂时不可用");
    }
  }

  private void finishAsync(HttpServletRequest request, HttpServletResponse response, UUID id, String employee) {
    request.getAsyncContext().addListener(new AsyncListener() {
      @Override public void onComplete(AsyncEvent event) { audit.finish(id, employee, response.getStatus(), null); }
      @Override public void onTimeout(AsyncEvent event) {}
      @Override public void onError(AsyncEvent event) {}
      @Override public void onStartAsync(AsyncEvent event) { event.getAsyncContext().addListener(this); }
    });
  }

  private static final class BodyRequest extends HttpServletRequestWrapper {
    private final byte[] body;

    BodyRequest(HttpServletRequest request, byte[] body) {
      super(request);
      this.body = body;
    }

    @Override
    public ServletInputStream getInputStream() {
      var stream = new ByteArrayInputStream(body);
      return new ServletInputStream() {
        public int read() {
          return stream.read();
        }

        public boolean isFinished() {
          return stream.available() == 0;
        }

        public boolean isReady() {
          return true;
        }

        public void setReadListener(ReadListener listener) {
          throw new UnsupportedOperationException();
        }
      };
    }

    @Override
    public BufferedReader getReader() {
      return new BufferedReader(new InputStreamReader(getInputStream(), StandardCharsets.UTF_8));
    }
  }
}
