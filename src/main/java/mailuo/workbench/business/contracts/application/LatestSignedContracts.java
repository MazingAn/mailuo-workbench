package mailuo.workbench.business.contracts.application;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import mailuo.workbench.business.contracts.api.ContractFile.State;
import mailuo.workbench.business.contracts.port.out.SignedContractRegister;
import mailuo.workbench.platform.identity.api.AccessDenied;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.SharedBusinessReader;

/** 按读者能核验的签署日期查最近登记合同。登记基本信息与材料金额分别授权。 */
public final class LatestSignedContracts {
  private final SignedContractRegister register;
  private final ContractManagement management;
  private final SharedBusinessReader employees;

  public LatestSignedContracts(SignedContractRegister register, ContractManagement management, SharedBusinessReader employees) {
    this.register = register;
    this.management = management;
    this.employees = employees;
  }

  public record Row(String id, String number, String title, String signedOn, String amount, String currency, boolean priceVisible, boolean draftPrice) {}
  public record Result(List<Row> rows, int tieCount, int undated) {
    public Result { rows = List.copyOf(rows); }
  }

  public Result read(Actor actor, boolean price) {
    return read(actor, price, null, null);
  }

  public Result read(Actor actor, boolean price, LocalDate fromInclusive, LocalDate throughInclusive) {
    return select(actor, null, price, fromInclusive, throughInclusive).result();
  }

  record Selection(Result result, int registeredCount) {}

  Selection select(Actor actor, String customerId, boolean price, LocalDate fromInclusive, LocalDate throughInclusive) {
    if (!employees.activeEmployee(actor)) throw new AccessDenied();
    if (fromInclusive != null && throughInclusive != null && fromInclusive.isAfter(throughInclusive))
      throw new IllegalArgumentException("签署日期区间的开始日期不能晚于结束日期");
    LocalDate latest = null;
    int tied = 0, undated = 0, registeredCount = 0;
    var selected = new ArrayList<Row>(5);
    try (var dates = register.registeredDates(customerId)) {
      var candidates = dates.iterator();
      while (candidates.hasNext()) {
        var state = candidates.next();
        registeredCount++;
        var date = visibleDate(actor, state);
        if (date == null) { undated++; continue; }
        if ((fromInclusive != null && date.isBefore(fromInclusive)) ||
            (throughInclusive != null && date.isAfter(throughInclusive))) continue;
        if (latest != null && date.isBefore(latest)) continue;
        if (!date.equals(latest)) {
          latest = date;
          tied = 0;
          selected.clear();
        }
        tied++;
        if (selected.size() < 5) {
          var record = state.record();
          selected.add(new Row(record.id(), record.number(), record.title(), date.toString(), null, null, false, false));
        }
      }
    }
    if (price) selected.replaceAll(row -> withPrice(actor, row));
    return new Selection(new Result(selected, tied, undated), registeredCount);
  }

  private LocalDate visibleDate(Actor actor, State state) {
    if (!state.lifecycle().signedOnRestricted()) {
      var registered = date(state.lifecycle().signedOn());
      if (registered != null) return registered;
    }
    if (state.draft().signedOn() == null && (state.published() == null || state.published().signedOn() == null)) return null;
    try {
      return date(management.readOnlyItem(actor, state).signedOn());
    } catch (ContractManagement.Missing | AccessDenied hidden) {
      return null;
    }
  }

  private static LocalDate date(String value) {
    if (value == null || value.length() != 10) return null;
    try { return LocalDate.parse(value); }
    catch (DateTimeParseException invalidLegacyDate) { return null; }
  }

  private Row withPrice(Actor actor, Row row) {
    var registered = register.registeredPrice(row.id());
    if (registered.isEmpty()) return row;
    try {
      var price = management.readOnlyPrice(actor, registered.get());
      return new Row(row.id(), row.number(), row.title(), row.signedOn(), price.amount(), price.currency(), true, price.draft());
    } catch (ContractManagement.Missing | AccessDenied hidden) {
      return row;
    }
  }
}
