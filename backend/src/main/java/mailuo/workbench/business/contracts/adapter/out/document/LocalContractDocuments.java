package mailuo.workbench.business.contracts.adapter.out.document;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import mailuo.workbench.business.contracts.api.ContractIntake.*;
import mailuo.workbench.business.contracts.application.ContractIntakeService;
import mailuo.workbench.business.contracts.application.ContractManagement;
import mailuo.workbench.business.contracts.port.out.ContractDocumentProcessing;
import mailuo.workbench.business.contracts.port.out.ContractModel;
import mailuo.workbench.platform.identity.api.Actor;
import tools.jackson.databind.json.JsonMapper;

/** 文档暂存、识别进程、按页队列及清理统一由技术适配器持有。 */
public final class LocalContractDocuments implements ContractDocumentProcessing {
  private final ContractScanOcr ocr;
  private final ContractTextExtractor extractor;
  private final ContractExtractionJobs jobs;
  public LocalContractDocuments(ContractManagement access, Clock clock, ContractScanOcr ocr, ContractModel model, JsonMapper json) {
    this.ocr = ocr;
    extractor = new ContractTextExtractor(ocr);
    jobs = new ContractExtractionJobs(access, extractor, clock, model == null ? null : new ContractPageVision(model, json));
  }
  @Override public AgentSource analyze(String extension, InputStream file, boolean includeText) throws IOException {
    var staged = stage(file);
    try { return extractor.analyze(extension, staged, includeText); }
    finally { Files.deleteIfExists(staged); }
  }
  @Override public ExtractionResult start(Actor actor, String customer, String extension, InputStream file,
      boolean includeText, boolean keepSource, Consumer<ExtractionProgress> report) throws IOException {
    return jobs.start(actor, customer, extension, stage(file), includeText, keepSource, report);
  }
  @Override public OcrPage geometry(InputStream file, int page) throws IOException {
    var staged = stage(file);
    try { return jobs.geometry(staged, page); }
    finally { Files.deleteIfExists(staged); }
  }
  @Override public ExtractionResult retry(Actor actor, UUID id, List<Integer> pages, boolean includeText, Consumer<ExtractionProgress> report) throws IOException {
    return jobs.retry(actor, id, pages, includeText, report);
  }
  @Override public ExtractionResult review(Actor actor, String customer, ExtractionResult source, List<Integer> pages, Consumer<ExtractionProgress> report) {
    return jobs.review(actor, customer, source, pages, report);
  }
  @Override public ExtractionResult snapshot(Actor actor, UUID id) { return jobs.snapshot(actor, id); }
  @Override public void discard(Actor actor, UUID id) throws IOException { jobs.discard(actor, id); }
  private static Path stage(InputStream file) throws IOException {
    var source = ContractIntakeService.nonEmpty(file);
    var staged = Files.createTempFile("mailuo-contract-preview-", ".tmp");
    try {
      try (var output = Files.newOutputStream(staged)) { source.transferTo(output); }
      return staged;
    } catch (IOException | RuntimeException failure) { Files.deleteIfExists(staged); throw failure; }
  }
  @Override public void close() { jobs.close(); if (ocr != null) ocr.close(); }
}
