package mailuo.workbench.business.contracts.api;

import com.fasterxml.jackson.annotation.JsonFormat;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** 已签合同的履约状态。材料修订和审核另有版本。 */
public final class ContractLifecycle {
  private ContractLifecycle() {}

  public enum Status {
    UNRECORDED, PENDING, IN_PROGRESS, COMPLETED, TERMINATED;

    boolean terminal() { return this == COMPLETED || this == TERMINATED; }
  }

  public record Initial(String signedOn, Status status, String effectiveOn, String note)
      implements ContractFile.StrictInput {
    public Initial {
      signedOn = date(signedOn, "签署日期");
      status = status == null ? Status.PENDING : status;
      effectiveOn = date(effectiveOn, "状态生效日期");
      if (status == Status.UNRECORDED) {
        if (effectiveOn != null || (note != null && !note.isBlank()))
          throw new IllegalArgumentException("待补录状态不能填写生效日期或履约说明");
        note = null;
      } else {
        note = ContractLifecycle.note(status, note);
      }
      requireChronology(signedOn, effectiveOn);
    }
  }

  public record Update(Long version, Status status, String effectiveOn, String note)
      implements ContractFile.StrictInput {
    public Update {
      if (version == null || version < 0) throw new IllegalArgumentException("履约状态版本无效");
      effectiveOn = date(effectiveOn, "状态生效日期");
      note = ContractLifecycle.note(status, note);
    }
  }

  public record Event(Status from, Status status, String effectiveOn, String note, String recordedBy,
                      @JsonFormat(shape = JsonFormat.Shape.STRING) Instant recordedAt, boolean materialRestricted) {
    Event redactMaterialNote() {
      return materialRestricted && note != null
          ? new Event(from, status, effectiveOn, null, recordedBy, recordedAt, true) : this;
    }
  }

  public record Snapshot(long version, Status status, String signedOn, boolean signedOnRestricted,
                         String effectiveOn, List<Event> history) {
    public Snapshot { history = List.copyOf(history); }

    public static Snapshot unrecorded(String signedOn) {
      return new Snapshot(0, Status.UNRECORDED, signedOn, true, null, List.of());
    }

    public static Snapshot register(Initial initial, String employeeId, Instant now) {
      return register(initial, employeeId, now, true);
    }

    public static Snapshot register(Initial initial, String employeeId, Instant now, boolean materialRestricted) {
      var input = initial == null ? new Initial(null, Status.PENDING, null, null) : initial;
      var first = new Event(null, input.status(), input.effectiveOn(), input.note(), employeeId, now, materialRestricted);
      return new Snapshot(1, input.status(), input.signedOn(), false, input.effectiveOn(), List.of(first));
    }

    public Snapshot forReader(boolean canReadMaterial) {
      if (canReadMaterial) return this;
      return new Snapshot(version, status, signedOnRestricted ? null : signedOn, signedOnRestricted, effectiveOn,
          history.stream().map(Event::redactMaterialNote).toList());
    }

    public boolean hasSameRegistration(Snapshot requested) {
      if (requested == null || history.isEmpty() || requested.history.isEmpty()) return false;
      var first = history.getFirst();
      var expected = requested.history.getFirst();
      return Objects.equals(signedOn, requested.signedOn) && first.status() == expected.status()
          && Objects.equals(first.effectiveOn(), expected.effectiveOn()) && Objects.equals(first.note(), expected.note())
          && first.recordedBy().equals(expected.recordedBy());
    }

    public List<Status> nextStatuses() {
      return switch (status) {
        case UNRECORDED -> List.of(Status.PENDING, Status.IN_PROGRESS, Status.COMPLETED, Status.TERMINATED);
        case PENDING -> List.of(Status.IN_PROGRESS, Status.COMPLETED, Status.TERMINATED);
        case IN_PROGRESS -> List.of(Status.COMPLETED, Status.TERMINATED);
        case COMPLETED, TERMINATED -> List.of();
      };
    }

    public Snapshot advance(Update update, String employeeId, Instant now) {
      return advance(update, employeeId, now, true);
    }

    public Snapshot advance(Update update, String employeeId, Instant now, boolean materialRestricted) {
      if (version != update.version()) {
        var last = history.isEmpty() ? null : history.getLast();
        if (update.version() == version - 1 && last != null && last.from() != null
            && last.recordedBy().equals(employeeId) && last.status() == update.status()
            && Objects.equals(last.effectiveOn(), update.effectiveOn()) && Objects.equals(last.note(), update.note()))
          return this;
        throw conflict();
      }
      if (!nextStatuses().contains(update.status()))
        throw new IllegalStateException("当前合同状态不允许所选变更");
      requireChronology(signedOn, update.effectiveOn());
      var lastKnownDate = history.stream().map(Event::effectiveOn).filter(Objects::nonNull).max(String::compareTo);
      if (lastKnownDate.isPresent() && update.effectiveOn() != null && update.effectiveOn().compareTo(lastKnownDate.get()) < 0)
        throw new IllegalArgumentException("状态生效日期不能早于已登记的履约日期");
      var events = new ArrayList<>(history);
      events.add(new Event(status, update.status(), update.effectiveOn(), update.note(), employeeId, now, materialRestricted));
      return new Snapshot(version + 1, update.status(), signedOn, signedOnRestricted, update.effectiveOn(), events);
    }
  }

  public record View(Snapshot state, List<Status> nextStatuses) {}

  public static IllegalStateException conflict() {
    return new IllegalStateException("合同履约状态已变化，请刷新后再操作");
  }

  private static String note(Status status, String value) {
    if (status == null || status == Status.UNRECORDED) throw new IllegalArgumentException("请选择合同履约状态");
    if (value == null || value.isBlank()) {
      if (status.terminal()) throw new IllegalArgumentException("请填写完结或终止依据");
      return null;
    }
    return ContractFile.text(value.strip(), 500);
  }

  static String date(String value, String label) {
    if (value == null || value.isBlank()) return null;
    var clean = value.strip();
    try {
      if (!clean.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}") || clean.startsWith("0000"))
        throw new IllegalArgumentException(label + "须填写有效的年、月、日");
      return LocalDate.parse(clean).toString();
    } catch (DateTimeParseException failure) {
      throw new IllegalArgumentException(label + "须填写有效的年、月、日", failure);
    }
  }

  private static void requireChronology(String signedOn, String effectiveOn) {
    if (signedOn != null && effectiveOn != null && effectiveOn.compareTo(signedOn) < 0)
      throw new IllegalArgumentException("状态生效日期不能早于签署日期");
  }
}
