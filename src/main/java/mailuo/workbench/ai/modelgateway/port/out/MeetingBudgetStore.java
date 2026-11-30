package mailuo.workbench.ai.modelgateway.port.out;

import java.util.UUID;
import mailuo.workbench.ai.modelgateway.api.MeetingBudget.*;

public interface MeetingBudgetStore {
  Snapshot read(boolean canManage);
  Snapshot update(Settings settings);
  void recordAsr(UUID scope, UUID chunkId, long audioMs);
}
