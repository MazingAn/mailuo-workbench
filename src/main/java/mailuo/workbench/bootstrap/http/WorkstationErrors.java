package mailuo.workbench.bootstrap.http;

import com.mongodb.MongoSocketException;
import com.mongodb.MongoTimeoutException;
import java.util.Map;
import java.util.UUID;
import mailuo.workbench.ai.conversation.application.TurnIntent;
import mailuo.workbench.ai.modelgateway.api.ModelExecution;
import mailuo.workbench.platform.identity.api.InvalidSessionException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public final class WorkstationErrors {
  @ExceptionHandler(ModelExecution.Blocked.class)
  public ResponseEntity<Map<String, String>> modelBlocked(ModelExecution.Blocked blocked) {
    return intentUnavailable(IntentCompletionGateway.modelFailure(blocked));
  }

  @ExceptionHandler(TurnIntent.Unavailable.class)
  public ResponseEntity<Map<String, String>> intentUnavailable(TurnIntent.Unavailable failure) {
    HttpStatus status = switch (failure.reason()) {
      case NOT_AUTHORIZED -> HttpStatus.FORBIDDEN;
      case DAILY_QUOTA -> HttpStatus.TOO_MANY_REQUESTS;
      case INVALID_CONTEXT -> HttpStatus.BAD_REQUEST;
      case NO_DEFAULT, TIMEOUT, INTERRUPTED, UNAVAILABLE, INVALID_PLAN -> HttpStatus.SERVICE_UNAVAILABLE;
    };
    return ResponseEntity.status(status).cacheControl(CacheControl.noStore())
        .body(Map.of("code", "INTENT_" + failure.reason().name(), "message", failure.publicMessage()));
  }

  @ExceptionHandler(mailuo.workbench.business.invoices.api.FinanceLedger.Missing.class)
  public ResponseEntity<Map<String,String>> missingFinanceItem() {
    return ResponseEntity.status(404).cacheControl(CacheControl.noStore())
        .body(Map.of("code","FINANCE_NOT_FOUND","message","找不到可访问的财务资料"));
  }
  @ExceptionHandler(mailuo.workbench.business.invoices.api.InvoiceFile.Missing.class)
  public ResponseEntity<Map<String,String>> missingInvoice(){return ResponseEntity.status(404).cacheControl(CacheControl.noStore()).body(Map.of("code","INVOICE_NOT_FOUND","message","找不到可访问的发票资料"));}
  @ExceptionHandler(mailuo.workbench.business.projects.api.ProjectReferences.Missing.class)
  public ResponseEntity<Map<String, String>> missingProject() {
    return ResponseEntity.status(404).cacheControl(CacheControl.noStore())
        .body(Map.of("code", "PROJECT_NOT_FOUND", "message", "找不到可访问的项目或关联合同"));
  }

  @ExceptionHandler(mailuo.workbench.ai.conversation.application.AgentConversations.Missing.class)
  public ResponseEntity<Map<String, String>> missingConversation() {
    return ResponseEntity.status(404).cacheControl(CacheControl.noStore())
        .body(Map.of("code", "CONVERSATION_NOT_FOUND", "message", "对话不存在"));
  }
  @ExceptionHandler(mailuo.workbench.ai.transcription.api.SpeechProcessing.Unavailable.class)
  public ResponseEntity<Map<String, String>> speechUnavailable(RuntimeException failure) {
    return ResponseEntity.status(503).cacheControl(CacheControl.noStore())
        .body(Map.of("code", "SPEECH_UNAVAILABLE", "message", failure.getMessage()));
  }
  @ExceptionHandler(mailuo.workbench.ai.transcription.api.SpeechProcessing.Busy.class)
  public ResponseEntity<Map<String, String>> speechBusy(RuntimeException failure) {
    return ResponseEntity.status(429).cacheControl(CacheControl.noStore())
        .body(Map.of("code", "SPEECH_BUSY", "message", failure.getMessage()));
  }
  @ExceptionHandler(mailuo.workbench.platform.task.api.TaskReferences.Unavailable.class)
  public ResponseEntity<Map<String, String>> unavailableTaskReference() {
    return ResponseEntity.status(404).cacheControl(CacheControl.noStore())
        .body(Map.of("code", "TASK_NOT_FOUND", "message", "找不到可关联的任务"));
  }

  @ExceptionHandler(mailuo.workbench.business.contracts.application.ContractManagement.Missing.class)
  public ResponseEntity<Map<String, String>> missingContract() {
    return ResponseEntity.status(404).cacheControl(CacheControl.noStore())
        .body(Map.of("code", "CONTRACT_NOT_FOUND", "message", "找不到可访问的合同"));
  }
  @ExceptionHandler(mailuo.workbench.business.crm.api.CustomerDirectory.Missing.class)
  public ResponseEntity<Map<String, String>> missingCustomer() {
    return ResponseEntity.status(404).cacheControl(CacheControl.noStore())
        .body(Map.of("code", "CUSTOMER_NOT_FOUND", "message", "找不到可访问的客户"));
  }

  @ExceptionHandler(mailuo.workbench.business.crm.api.CustomerFeedback.Missing.class)
  public ResponseEntity<Map<String, String>> missingCustomerFeedback() {
    return ResponseEntity.status(404).cacheControl(CacheControl.noStore())
        .body(Map.of("code", "CUSTOMER_FEEDBACK_NOT_FOUND", "message", "找不到该条客户评价"));
  }

  @ExceptionHandler(mailuo.workbench.platform.metrics.api.MonthlyMetrics.Missing.class)
  public ResponseEntity<Map<String, String>> missingReport() {
    return ResponseEntity.status(404).cacheControl(CacheControl.noStore())
        .body(Map.of("code", "REPORT_NOT_FOUND", "message", "指标或本次统计结果不可用，请重新查询"));
  }

  @ExceptionHandler(mailuo.workbench.ai.enterpriseagent.application.EnterpriseReportAccess.InvalidCredential.class)
  public ResponseEntity<Map<String, String>> invalidReportService() {
    return ResponseEntity.status(401).header(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
        .cacheControl(CacheControl.noStore())
        .body(Map.of("code", "INVALID_SERVICE_CREDENTIAL", "message", "企业报表工具凭据无效"));
  }

  @ExceptionHandler(mailuo.workbench.platform.submission.api.ManualFiles.Missing.class)
  public ResponseEntity<Map<String, String>> missingFile() {
    return ResponseEntity.status(404).cacheControl(CacheControl.noStore())
        .body(Map.of("code", "FILE_NOT_FOUND", "message", "文件或回执不存在"));
  }

  @ExceptionHandler(mailuo.workbench.platform.submission.api.ManualFiles.Conflict.class)
  public ResponseEntity<Map<String, String>> conflictingFile() {
    return ResponseEntity.status(409).body(Map.of("code", "IDEMPOTENCY_CONFLICT",
        "message", "同一请求键已用于不同内容"));
  }

  @ExceptionHandler(mailuo.workbench.platform.task.application.WorkTasks.Forbidden.class)
  public ResponseEntity<Map<String, String>> taskForbidden() {
    return ResponseEntity.status(403)
        .body(Map.of("code", "TASK_FORBIDDEN", "message", "当前账号无权处理此任务"));
  }

  @ExceptionHandler(mailuo.workbench.platform.task.application.WorkTasks.Missing.class)
  public ResponseEntity<Map<String, String>> taskMissing() {
    return ResponseEntity.status(404).body(Map.of("code", "TASK_NOT_FOUND", "message", "任务不存在"));
  }

  @ExceptionHandler(mailuo.workbench.platform.identity.api.AccessDenied.class)
  public ResponseEntity<Map<String, String>> forbidden() {
    return ResponseEntity.status(403)
        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
        .cacheControl(CacheControl.noStore())
        .body(Map.of("code", "FORBIDDEN", "message", "当前账号无权操作该资料或功能"));
  }

  @ExceptionHandler(IllegalArgumentException.class)
  public ResponseEntity<Map<String, String>> invalid(IllegalArgumentException failure) {
    return ResponseEntity.badRequest()
        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
        .body(Map.of("code", "INVALID_INPUT", "message", failure.getMessage()));
  }

  @ExceptionHandler(IllegalStateException.class)
  public ResponseEntity<Map<String, String>> conflict(IllegalStateException failure) {
    return ResponseEntity.status(409)
        .body(Map.of("code", "CONFLICT", "message", failure.getMessage()));
  }

  @ExceptionHandler(mailuo.workbench.platform.persistence.api.RelationalDatabase.Unavailable.class)
  public ResponseEntity<Map<String, String>> sqlUnavailable() {
    return ResponseEntity.status(503)
        .body(Map.of("code", "SQL_UNAVAILABLE", "message", "关系数据库暂时不可用，请稍后重试"));
  }

  @ExceptionHandler(InvalidSessionException.class)
  public ResponseEntity<Map<String, String>> unauthorized(InvalidSessionException failure) {
    return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
        .header(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
        .cacheControl(CacheControl.noStore())
        .body(
            Map.of(
                "code",
                "INVALID_SESSION",
                "message",
                failure.getMessage(),
                "traceId",
                UUID.randomUUID().toString()));
  }

  @ExceptionHandler({MongoSocketException.class, MongoTimeoutException.class})
  public ResponseEntity<Map<String, String>> databaseUnavailable() {
    return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
        .cacheControl(CacheControl.noStore())
        .body(Map.of("code", "DATABASE_UNAVAILABLE", "message", "暂时无法连接公司数据库"));
  }
}
