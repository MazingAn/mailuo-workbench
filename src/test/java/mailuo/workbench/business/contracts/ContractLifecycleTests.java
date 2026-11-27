package mailuo.workbench.business.contracts;

import static mailuo.workbench.business.contracts.api.ContractLifecycle.Status.*;
import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;
import mailuo.workbench.business.contracts.api.ContractLifecycle.Initial;
import mailuo.workbench.business.contracts.api.ContractLifecycle.Snapshot;
import mailuo.workbench.business.contracts.api.ContractLifecycle.Update;
import org.junit.jupiter.api.Test;

class ContractLifecycleTests {
  private static final Instant NOW = Instant.parse("2026-11-20T00:00:00Z");

  @Test
  void tracksProgressWithoutInventingUnknownDatesAndPreventsBackdating() {
    var initial = Snapshot.register(new Initial("2026-10-01", PENDING, null, null), "sales", NOW);
    var active = initial.advance(new Update(1L, IN_PROGRESS, "2026-10-15", null), "sales", NOW);
    assertNull(active.history().getFirst().effectiveOn());
    assertThrows(IllegalArgumentException.class,
        () -> active.advance(new Update(2L, COMPLETED, "2026-10-14", "验收单"), "sales", NOW));
    var completed = active.advance(new Update(2L, COMPLETED, "2026-11-20", "验收单"), "sales", NOW);
    assertEquals(COMPLETED, completed.status());
    assertTrue(completed.nextStatuses().isEmpty());
    assertThrows(IllegalStateException.class,
        () -> completed.advance(new Update(3L, IN_PROGRESS, null, null), "sales", NOW));
  }

  @Test
  void requiresClosingBasisAndAllowsHistoricRecordsWithUnknownExactDates() {
    assertThrows(IllegalArgumentException.class, () -> new Initial(null, COMPLETED, null, null));
    assertThrows(IllegalArgumentException.class, () -> new Initial("2026-11-12", TERMINATED, "2026-11-11", "协议"));
    assertThrows(IllegalArgumentException.class, () -> new Update(null, PENDING, null, null));
    var historical = Snapshot.register(new Initial(null, TERMINATED, null, "原终止协议"), "sales", NOW);
    assertEquals(TERMINATED, historical.status());
    assertNull(historical.effectiveOn());
    assertNull(historical.signedOn());
  }
}
