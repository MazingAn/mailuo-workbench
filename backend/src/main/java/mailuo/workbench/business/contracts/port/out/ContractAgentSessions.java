package mailuo.workbench.business.contracts.port.out;

import java.time.LocalDate;
import java.util.UUID;
import java.util.List;
import mailuo.workbench.business.contracts.api.ContractIntake.AgentResult;
import mailuo.workbench.business.contracts.api.ContractIntake.ExtractionResult;
import mailuo.workbench.business.contracts.api.ContractIntake.Session;
import mailuo.workbench.business.contracts.api.ContractIntake.SessionTurn;
import mailuo.workbench.business.contracts.api.ContractIntake.TextBatch;

public interface ContractAgentSessions {
  void start(UUID id, String owner, String customer);
  default void start(UUID id, String owner, String customer, LocalDate referenceOn) { start(id, owner, customer); }
  default LocalDate referenceDate(UUID id, String owner) { return null; }
  String customer(UUID id, String owner);
  default void associate(UUID id, String owner, String customer) { throw new UnsupportedOperationException(); }
  void ensureFollowUp(UUID id, String owner, String customerId, String contractId);
  List<SessionTurn> followUpTurns(UUID id, String owner);
  Session history(UUID id, String owner);
  void append(UUID id, String owner, String instruction, AgentResult result);
  void saveSource(UUID id, String owner, ExtractionResult result, boolean initial);
  ExtractionResult source(UUID id, String owner);
  default mailuo.workbench.business.contracts.api.ContractIntake.OcrPage ocrPage(UUID id, String owner, int page) {
    return source(id, owner).ocrPages().get(page);
  }
  default void saveOcrPage(UUID id, String owner, mailuo.workbench.business.contracts.api.ContractIntake.OcrPage page) {
    throw new UnsupportedOperationException("当前存储不支持原文定位");
  }
  default TextBatch sourceBatch(UUID id, String owner, int index) {
    var batches = source(id, owner).source().batches();
    if (index < 0 || index >= batches.size()) throw new IllegalArgumentException("Harness 批次不存在");
    return batches.get(index);
  }
}
