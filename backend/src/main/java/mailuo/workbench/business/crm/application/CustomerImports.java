package mailuo.workbench.business.crm.application;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import mailuo.workbench.business.crm.api.CrmPositionAccess;
import mailuo.workbench.business.crm.api.CustomerDirectory;
import mailuo.workbench.business.crm.port.out.CustomerStore;
import mailuo.workbench.business.crm.api.CustomerCard;
import mailuo.workbench.business.crm.api.CustomerCard.Type;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.AccessDenied;

public final class CustomerImports {
  public record Row(int line, String id, String name, String company, String phone, String email, String notes,
                    List<String> aliases, String expectedCompanyId) {}
  public record Batch(Type type, String organizationId, List<Row> rows) {}
  public enum Status { READY, ALREADY_IMPORTED, IMPORTED, ERROR }
  public record Result(int line, String name, Status status, String message, String customerId, String companyId,
                       String companyName, String customerNumber) {}
  private record Prepared(Result result, CustomerCard card, String key) {}

  private final CrmCustomers customers;
  private final CustomerStore store;
  private final CrmPositionAccess access;

  public CustomerImports(CrmCustomers customers, CustomerStore store, CrmPositionAccess access) {
    this.customers = customers;
    this.store = store;
    this.access = access;
  }

  public List<Result> handle(Actor actor, Batch batch, boolean commit) {
    if (batch.type() == null || batch.organizationId() == null || batch.organizationId().isBlank())
      throw new IllegalArgumentException("请选择客户类型和负责部门");
    if (!access.canImport(actor, batch.organizationId(), batch.type())) throw new AccessDenied();
    if (batch.rows() == null || batch.rows().isEmpty() || batch.rows().size() > 200)
      throw new IllegalArgumentException("每次导入 1 至 200 条客户资料");

    var ids = new HashSet<String>();
    var lines = new HashSet<Integer>();
    var prepared = new ArrayList<Prepared>();
    for (var row : batch.rows()) {
      if (row == null || row.line() < 1 || !lines.add(row.line())) throw new IllegalArgumentException("导入行号无效或重复");
      prepared.add(prepare(actor, batch, row, ids, commit));
    }
    if (!commit || prepared.stream().anyMatch(row -> row.result().status() == Status.ERROR))
      return prepared.stream().map(Prepared::result).toList();
    return prepared.stream().map(row -> save(actor, row)).toList();
  }

  private Prepared prepare(Actor actor, Batch batch, Row row, HashSet<String> ids, boolean commit) {
    try {
      var company = resolveCompany(actor, batch.type(), clean(row.company()));
      var companyId = company == null ? null : company.id();
      var companyName = company == null ? null : company.name();
      if (commit && !java.util.Objects.equals(companyId, row.expectedCompanyId()))
        throw new IllegalStateException("归口企业与预览结果不同，请重新预检");
      var providedNumber = clean(row.id());
      var name = clean(row.name());
      var phone = clean(row.phone());
      var email = clean(row.email());
      if (name == null) throw new IllegalArgumentException("请填写客户名称");
      var id = providedNumber == null ? generatedId(batch, name, phone, email, companyId) : providedNumber;
      var card = new CustomerCard(id, name, batch.organizationId(), null, null, phone, email,
          clean(row.notes()), true, 0, batch.type(), companyId, row.aliases());
      if (!ids.add(id)) throw new IllegalArgumentException("文件内客户编号或客户资料重复");
      var key = "crm-import/" + actor.employeeId() + "/" + id;
      if (store.findCreation(key, actor.employeeId(), card).isPresent()) {
        var saved = customers.committedCreation(actor, card, key);
        return new Prepared(new Result(row.line(), name, Status.ALREADY_IMPORTED, "已导入", id, companyId, companyName,
            saved.customerNumber()), card, key);
      }
      if (store.idInUse(id)) throw new IllegalArgumentException("客户编号已使用，请核对现有档案");
      customers.validateNewCard(actor, card);
      return new Prepared(new Result(row.line(), name, Status.READY, "可导入", id, companyId, companyName, providedNumber),
          card, key);
    } catch (CustomerDirectory.Missing | AccessDenied failure) {
      return problem(row.line(), row.name(), "客户归口或资料超出当前权限");
    } catch (IllegalArgumentException | IllegalStateException failure) {
      return problem(row.line(), row.name(), failure.getMessage());
    }
  }

  private Result save(Actor actor, Prepared row) {
    var result = row.result();
    if (result.status() != Status.READY) return result;
    try {
      var saved = customers.create(actor, row.card(), row.key());
      return new Result(result.line(), saved.name(), Status.IMPORTED, "已导入", saved.id(), saved.companyId(),
          result.companyName(), saved.customerNumber());
    } catch (CustomerDirectory.Missing | AccessDenied failure) {
      return problem(result.line(), result.name(), "客户归口或资料超出当前权限").result();
    } catch (IllegalArgumentException | IllegalStateException failure) {
      return problem(result.line(), result.name(), failure.getMessage()).result();
    }
  }

  private CrmCustomers.CompanyMatch resolveCompany(Actor actor, Type type, String company) {
    if (company == null) return null;
    if (type == Type.COMPANY) throw new IllegalArgumentException("只有自然人可填写归口企业");
    var matches = customers.matchCompanies(actor, company, 2);
    if (matches.isEmpty()) throw new IllegalArgumentException("找不到可查看且启用的归口企业");
    if (matches.size() > 1) throw new IllegalArgumentException("归口企业命中多家，请使用唯一客户编号");
    return matches.getFirst();
  }

  private static String generatedId(Batch batch, String name, String phone, String email, String companyId) {
    var identity = batch.organizationId() + "\0" + batch.type() + "\0" + CustomerCard.lookupKey(name);
    if (batch.type() == Type.PERSON) identity += "\0" + empty(phone) + "\0" + empty(email) + "\0" + empty(companyId);
    return "import-" + UUID.nameUUIDFromBytes(identity.getBytes(StandardCharsets.UTF_8));
  }

  private static String empty(String value) { return value == null ? "" : value; }
  private static String clean(String value) { return value == null || value.isBlank() ? null : value.strip(); }
  private static Prepared problem(int line, String name, String message) {
    return new Prepared(new Result(line, name, Status.ERROR, message, null, null, null, null), null, null);
  }
}
