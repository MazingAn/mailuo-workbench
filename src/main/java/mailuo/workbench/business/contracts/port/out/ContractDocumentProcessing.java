package mailuo.workbench.business.contracts.port.out;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import mailuo.workbench.business.contracts.api.ContractIntake.*;
import mailuo.workbench.platform.identity.api.Actor;

/** 文档技术能力端口：不向用例泄漏 PDFBox、文件路径、OCR 进程或像素格式。 */
public interface ContractDocumentProcessing extends AutoCloseable {
  AgentSource analyze(String extension, InputStream file, boolean includeText) throws IOException;
  ExtractionResult start(Actor actor, String customer, String extension, InputStream file, boolean includeText,
      boolean keepSource, Consumer<ExtractionProgress> report) throws IOException;
  OcrPage geometry(InputStream file, int page) throws IOException;
  ExtractionResult retry(Actor actor, UUID id, List<Integer> pages, boolean includeText, Consumer<ExtractionProgress> report) throws IOException;
  ExtractionResult review(Actor actor, String customer, ExtractionResult source, List<Integer> pages, Consumer<ExtractionProgress> report);
  ExtractionResult snapshot(Actor actor, UUID id);
  void discard(Actor actor, UUID id) throws IOException;
  @Override void close();
}
