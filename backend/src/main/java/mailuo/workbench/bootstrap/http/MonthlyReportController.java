package mailuo.workbench.bootstrap.http;

import jakarta.servlet.http.HttpServletRequest;
import java.time.YearMonth;
import java.util.Set;
import mailuo.workbench.ai.enterpriseagent.application.EnterpriseReportAccess;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import mailuo.workbench.platform.identity.api.Identity;
import mailuo.workbench.platform.metrics.api.MonthlyMetrics;
import mailuo.workbench.platform.metrics.api.MonthlyMetrics.Scope;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping({"/api/v1/{channel:me|enterprise-agent}/reports",
    "/api/v1/enterprise-agent/{channel:delegations}/reports"})
public final class MonthlyReportController {
  private record Reader(String id, Scope scope) {}

  private final Identity employees;
  private final EnterpriseReportAccess enterprise;
  private final MonthlyMetrics metrics;

  public MonthlyReportController(Identity employees, EnterpriseReportAccess enterprise, MonthlyMetrics metrics) {
    this.employees = employees;
    this.enterprise = enterprise;
    this.metrics = metrics;
  }

  private Reader reader(String channel, HttpServletRequest request) {
    String header = request.getHeader("Authorization");
    if (channel.equals("enterprise-agent")) {
      String service = enterprise.authenticateService(header);
      request.setAttribute("authenticated.actor", service);
      return new Reader(service, Scope.COMPANY);
    }
    var employee = employees.currentActor(BearerSessionToken.from(header));
    return switch (channel) {
      case "me" -> new Reader(employee.employeeId(), Scope.SELF);
      case "delegations" -> new Reader(enterprise.delegate(employee), Scope.COMPANY);
      default -> throw new MonthlyMetrics.Missing();
    };
  }

  @PostMapping("/{metric}")
  public MonthlyMetrics.Summary query(@PathVariable String channel, @PathVariable String metric,
      @RequestBody(required = false) JsonNode body, HttpServletRequest request) {
    var reader = reader(channel, request);
    if (!request.getParameterMap().isEmpty())
      throw new IllegalArgumentException("查询月份请放入请求正文");
    return metrics.query(metric, month(body), reader.id(), reader.scope());
  }

  private static YearMonth month(JsonNode body) {
    if (body == null) return null;
    if (!body.isObject() || body.properties().stream().anyMatch(field -> !field.getKey().equals("month")))
      throw new IllegalArgumentException("月度统计只接受可选的 month 字段");
    if (!body.has("month")) return null;
    var value = body.get("month");
    if (!value.isTextual() || !value.asText().matches("[0-9]{4}-(0[1-9]|1[0-2])"))
      throw new IllegalArgumentException("月份格式须为 YYYY-MM");
    return YearMonth.parse(value.asText());
  }

  @GetMapping("/{metric}/{reportId}/evidence")
  public MonthlyMetrics.EvidencePage evidence(@PathVariable String channel, @PathVariable String metric,
      @PathVariable String reportId, @RequestParam(required = false) String organizationId,
      @RequestParam(required = false) String cursor, @RequestParam(defaultValue = "30") int limit,
      HttpServletRequest request) {
    var reader = reader(channel, request);
    if (!Set.of("organizationId", "cursor", "limit").containsAll(request.getParameterMap().keySet()))
      throw new IllegalArgumentException("明细只接受部门、游标和每页数量");
    return metrics.evidence(metric, reportId, organizationId, cursor, limit, reader.id(), reader.scope());
  }
}
