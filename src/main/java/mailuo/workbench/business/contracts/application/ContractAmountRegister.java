package mailuo.workbench.business.contracts.application;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Currency;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.TreeMap;
import mailuo.workbench.business.contracts.api.ContractFile.State;
import mailuo.workbench.business.contracts.port.out.SignedContractRegister;
import mailuo.workbench.platform.identity.api.AccessDenied;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.SharedBusinessReader;

/** Each current registration contributes at most one material revision under the reader's live grants. */
public final class ContractAmountRegister {
  private final SignedContractRegister register;
  private final ContractManagement management;
  private final SharedBusinessReader employees;

  public ContractAmountRegister(SignedContractRegister register, ContractManagement management, SharedBusinessReader employees) {
    this.register = register;
    this.management = management;
    this.employees = employees;
  }

  public record Price(String contractId, String number, String title, String customerId, long revision,
                      boolean draft, BigDecimal amount, String currency) {}
  public record Group(String currency, BigDecimal maximum, int tied, List<Price> winners) {}
  public record Ranking(int registered, boolean restricted, boolean undated, int incomplete, int drafts, List<Group> groups) {}
  public record Linked(String number, String title, Price price) {}

  private static final class Leaders {
    BigDecimal maximum;
    int tied;
    final List<Price> rows = new ArrayList<>();
    void consider(Price row) {
      int cmp = maximum == null ? 1 : row.amount().compareTo(maximum);
      if (cmp < 0) return;
      if (cmp > 0) {
        maximum = row.amount();
        rows.clear();
        tied = 0;
      }
      tied++;
      if (rows.size() < 5) rows.add(row);
    }
  }

  public Ranking maximum(Actor actor) {
    return maximum(actor, null, null);
  }

  public Ranking maximum(Actor actor, LocalDate fromInclusive, LocalDate throughInclusive) {
    requireEmployee(actor);
    boolean scoped = fromInclusive != null;
    if (scoped != (throughInclusive != null) || scoped && fromInclusive.isAfter(throughInclusive))
      throw new IllegalArgumentException("签订日期区间无效");
    int registered = 0, incomplete = 0, drafts = 0;
    boolean restricted = false, undated = false;
    var leaders = new TreeMap<String, Leaders>();
    var reader = management.priceReader(actor);
    try (var rows = register.registeredPrices()) {
      var cursor = rows.iterator();
      while (cursor.hasNext()) {
        var state = cursor.next();
        ContractManagement.ReadPrice material;
        try { material = reader.apply(state); }
        catch (ContractManagement.Missing | AccessDenied hidden) {
          // A scoped result must not reveal a hidden registration's date, even through its count.
          restricted = true;
          if (!scoped) registered++;
          continue;
        }
        if (scoped) {
          var date = state.lifecycle().signedOnRestricted() ? null : signedDate(state.lifecycle().signedOn());
          if (date == null) date = signedDate(material.signedOn());
          if (date == null) { undated = true; continue; }
          if (date.isBefore(fromInclusive) || date.isAfter(throughInclusive)) continue;
        }
        registered++;
        var price = price(state, material);
        if (price.draft()) drafts++;
        if (price.amount() == null || price.currency() == null) { incomplete++; continue; }
        leaders.computeIfAbsent(price.currency(), ignored -> new Leaders()).consider(price);
      }
    }
    var groups = leaders.entrySet().stream().map(entry -> {
      var group = entry.getValue();
      return new Group(entry.getKey(), group.maximum, group.tied, List.copyOf(group.rows));
    }).toList();
    return new Ranking(registered, restricted, undated, incomplete, drafts, groups);
  }

  private static LocalDate signedDate(String raw) {
    if (raw == null || raw.length() != 10) return null;
    try { return LocalDate.parse(raw); }
    catch (DateTimeParseException invalidLegacyDate) { return null; }
  }

  public Optional<Linked> linked(Actor actor, String contractId) {
    requireEmployee(actor);
    return register.registeredPrice(contractId).flatMap(state -> {
      try {
        var item = management.readOnlyItem(actor, state);
        Price price;
        try { price = price(state, management.readOnlyPrice(actor, state)); }
        catch (AccessDenied | ContractManagement.Missing amountUnavailable) { price = null; }
        return Optional.of(new Linked(item.number(), item.title(), price));
      } catch (AccessDenied | ContractManagement.Missing hidden) { return Optional.empty(); }
    });
  }

  private Price price(State state, ContractManagement.ReadPrice visible) {
    var record = state.record();
    String unit = null;
    if (visible.currency() != null) {
      try { unit = Currency.getInstance(visible.currency().strip().toUpperCase(Locale.ROOT)).getCurrencyCode(); }
      catch (IllegalArgumentException invalidCurrency) { /* Incomplete legacy registration. */ }
    }
    BigDecimal amount = null;
    if (visible.amount() != null && visible.amount().length() <= 64) {
      try {
        var parsed = new BigDecimal(visible.amount().strip());
        if (parsed.signum() >= 0 && parsed.scale() >= -18 && parsed.scale() <= 4 && parsed.precision() <= 46)
          amount = parsed.stripTrailingZeros();
      } catch (NumberFormatException invalidAmount) { /* Incomplete legacy registration. */ }
    }
    return new Price(record.id(), record.number(), record.title(), record.customerId(), visible.revision(),
        visible.draft(), amount, unit);
  }

  private void requireEmployee(Actor actor) {
    if (!employees.activeEmployee(actor)) throw new AccessDenied();
  }
}
