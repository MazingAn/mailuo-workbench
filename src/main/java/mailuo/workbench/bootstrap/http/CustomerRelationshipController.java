package mailuo.workbench.bootstrap.http;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import mailuo.workbench.bootstrap.ops.WorkstationDirectoryWriter;
import mailuo.workbench.business.crm.api.CustomerGraph;
import mailuo.workbench.business.crm.api.MarketCustomerAccess;
import mailuo.workbench.business.crm.application.CustomerRelationships;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.Identity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/crm")
public final class CustomerRelationshipController {
  public record StaffUpdate(Long version, String ownerId, List<String> collaboratorIds) {
    @JsonAnySetter
    public void rejectUnknown(String field, Object value) {
      throw new IllegalArgumentException("客户关系仅支持负责人和协作员工字段");
    }
  }

  private final CustomerRelationships relationships;
  private final MarketCustomerAccess marketCustomers;
  private final Identity identity;
  private final WorkstationDirectoryWriter writer;

  public CustomerRelationshipController(CustomerRelationships relationships, MarketCustomerAccess marketCustomers, Identity identity,
      WorkstationDirectoryWriter writer) {
    this.relationships = relationships;
    this.marketCustomers = marketCustomers;
    this.identity = identity;
    this.writer = writer;
  }

  private Actor actor(HttpServletRequest request) {
    return identity.currentActor(BearerSessionToken.from(request.getHeader("Authorization")));
  }

  @GetMapping("/customers/{id}/relationships")
  public CustomerGraph graph(@PathVariable String id, HttpServletRequest request) {
    // 图跨客户、人员及合同集合读取，期间客户调部门不能改变已校验的读取范围。
    return writer.call(() -> relationships.read(actor(request), id));
  }

  @PutMapping("/customers/{id}/relationships")
  public CustomerGraph replace(@PathVariable String id, @RequestBody StaffUpdate body,
      HttpServletRequest request) {
    return writer.call(() -> relationships.replace(actor(request), id, body.version(), body.ownerId(),
        body.collaboratorIds()));
  }

  @GetMapping("/customers/{id}/assignees")
  public List<CustomerGraph.Person> assignees(@PathVariable String id,
      @RequestParam(defaultValue = "") String q, HttpServletRequest request) {
    return writer.call(() -> relationships.assignees(actor(request), id, q));
  }

  @GetMapping("/me/market-customers")
  public List<MarketCustomerAccess.Customer> marketCustomers(HttpServletRequest request,
      @RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "0") int offset,
      @RequestParam(defaultValue = "50") int limit) {
    return writer.call(() -> marketCustomers.assigned(actor(request), q, offset, limit));
  }

  @GetMapping("/me/market-customers/{id}/relationships")
  public CustomerGraph assignedGraph(@PathVariable String id, HttpServletRequest request) {
    return writer.call(() -> relationships.readAssigned(actor(request), id));
  }
}
