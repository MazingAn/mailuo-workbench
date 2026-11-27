package mailuo.workbench.business.contracts.adapter.out.document;

import mailuo.workbench.business.contracts.application.ContractManagement;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import mailuo.workbench.business.contracts.api.ContractIntake.ExtractionProgress;
import mailuo.workbench.business.contracts.api.ContractIntake.ExtractionResult;
import mailuo.workbench.platform.identity.api.Actor;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.rendering.PDFRenderer;

/** Retains only the original and retry data needed by an unfinished intake conversation. */
final class ContractExtractionJobs implements AutoCloseable {
  private static final Duration RETENTION = Duration.ofHours(2);
  private final Map<UUID, Job> jobs = new ConcurrentHashMap<>();
  private final ContractManagement management;
  private final ContractTextExtractor extractor;
  private final Clock clock;
  private final ContractPageVision vision;
  private final java.util.concurrent.ScheduledExecutorService cleanup = Executors.newSingleThreadScheduledExecutor(
      Thread.ofPlatform().daemon().name("mailuo-contract-extraction-cleanup").factory());

  private static final class Job {
    private final Path original;
    private final String employee;
    private final String customer;
    private final Set<Integer> retryable;
    private final ReentrantLock lock = new ReentrantLock();
    private final Map<Integer, String> recovered = new HashMap<>();
    private final Map<Integer, String> pages;
    private final Map<Integer, mailuo.workbench.business.contracts.api.ContractIntake.OcrPage> geometry;
    private final List<String> notices;
    private ExtractionProgress progress;
    private volatile Instant expires;

    private Job(Path original, String employee, String customer, ContractTextExtractor.PdfReading reading, Instant expires) {
      this.original = original;
      this.employee = employee;
      this.customer = customer;
      this.progress = reading.progress();
      this.retryable = new HashSet<>(progress.failedPages());
      this.retryable.addAll(progress.reviewPages());
      this.pages = new TreeMap<>(reading.pages());
      this.geometry = new TreeMap<>(reading.ocrPages());
      this.notices = new ArrayList<>(reading.notices());
      this.expires = expires;
    }
  }

  ContractExtractionJobs(ContractManagement management, ContractTextExtractor extractor, Clock clock, ContractPageVision vision) {
    this.management = management;
    this.extractor = extractor;
    this.clock = clock;
    this.vision = vision;
    cleanup.scheduleWithFixedDelay(this::discardExpired, 15, 15, TimeUnit.MINUTES);
  }

  mailuo.workbench.business.contracts.api.ContractIntake.OcrPage geometry(Path original, int page) throws IOException {
    return extractor.readPdf(original, List.of(page), List.of(), ignored -> {}).ocrPages().get(page);
  }

  ExtractionResult start(Actor actor, String customer, String extension, Path original, boolean includeText, boolean keepSource,
      Consumer<ExtractionProgress> report) throws IOException {
    boolean retained = false;
    try {
      if (!extension.equals("pdf")) {
        var progress = new ExtractionProgress("reading", 0, 0, 0, 0, List.of(), List.of());
        report.accept(progress);
        var source = extractor.analyze(extension, original, includeText);
        var complete = complete(progress);
        var id = keepSource ? UUID.randomUUID() : null;
        return new ExtractionResult(id, complete, source);
      }
      var reading = extractor.readPdf(original, null, List.of(), report);
      var source = extractor.analyzePages(reading.pages(), reading.notices(), includeText);
      UUID id = null;
      if (keepSource || !reading.progress().failedPages().isEmpty()) {
        retained = !reading.progress().failedPages().isEmpty() || keepSource && !reading.progress().reviewPages().isEmpty();
        id = UUID.randomUUID();
        if (retained) jobs.put(id, new Job(original, actor.employeeId(), customer, reading, clock.instant().plus(RETENTION)));
      }
      return new ExtractionResult(id, reading.progress(), source, reading.ocrPages());
    } finally {
      if (!retained) Files.deleteIfExists(original);
    }
  }


  ExtractionResult retry(Actor actor, UUID id, List<Integer> requested, boolean includeText,
      Consumer<ExtractionProgress> report) throws IOException {
    var job = owned(actor, id);
    if (!job.lock.tryLock()) throw new IllegalStateException("这份合同正在重试，请等本批完成");
    boolean permitted = false;
    try {
      if (jobs.get(id) != job || !clock.instant().isBefore(job.expires)) throw missing();
      if (job.customer == null || job.customer.isBlank()) management.requireIntakeDiscovery(actor);
      else management.requireIntake(actor, job.customer, true);
      if (requested == null || requested.isEmpty() || requested.stream().anyMatch(page -> page == null || !job.retryable.contains(page))) {
        throw new IllegalArgumentException("只能重试本次录入中未识别或待视觉复核的页");
      }
      permitted = true;
      var pages = requested.stream().distinct().sorted().toList();
      var pending = pages.stream().filter(job.progress.failedPages()::contains).toList();
      var notices = List.<String>of();
      if (!pending.isEmpty()) {
        var reading = extractor.readPdfWithProgress(job.original, pending, job.progress, report);
        job.progress = reading.progress();
        job.geometry.putAll(reading.ocrPages());
        for (int page : pending) {
          if (!job.progress.failedPages().contains(page) && !job.progress.blankPages().contains(page)) {
            job.pages.put(page, reading.pages().get(page));
            job.recovered.put(page, reading.pages().get(page));
          }
        }
        notices = reading.notices();
      }
      var delta = new TreeMap<Integer, String>();
      for (int page : pages) if (job.recovered.containsKey(page)) delta.put(page, job.recovered.get(page));
      var source = extractor.analyzePages(delta, notices, includeText);
      return new ExtractionResult(id, job.progress, source, job.geometry);
    } finally {
      if (permitted) job.expires = clock.instant().plus(RETENTION);
      job.lock.unlock();
    }
  }

  ExtractionResult review(Actor actor, String customer, ExtractionResult fallback, List<Integer> selected,
      Consumer<ExtractionProgress> report) {
    if (fallback.retryId() == null || !jobs.containsKey(fallback.retryId())) return fallback;
    var job = owned(actor, fallback.retryId());
    if (!job.lock.tryLock()) throw new IllegalStateException("这份合同正在识别，请等本批完成");
    try {
      if (jobs.get(fallback.retryId()) != job || !clock.instant().isBefore(job.expires)) throw missing();
      if (customer == null) management.requireIntakeDiscovery(actor);
      else management.requireIntake(actor, customer, true);
      List<Integer> pending = selected == null ? job.progress.reviewPages()
          : selected.stream().distinct().sorted()
              .filter(page -> job.progress.reviewPages().contains(page) || job.progress.failedPages().contains(page)).toList();
      var completed = new TreeMap<Integer, String>();
      if (!pending.isEmpty() && vision != null) {
        var route = vision.route(actor);
        if (route.isEmpty()) {
          appendNotice(job, "当前账号没有可用的视觉模型，待复核页保留工作站识别结果。");
        } else {
          reviewPages(actor, job, route.get(), pending, completed, report);
        }
      }
      if (selected != null) {
        for (int page : selected) if (job.recovered.containsKey(page))
          completed.putIfAbsent(page, job.recovered.get(page));
      }
      var source = extractor.analyzePages(selected == null ? job.pages : completed, job.notices, true);
      return new ExtractionResult(fallback.retryId(), job.progress, source, job.geometry);
    } finally {
      job.expires = clock.instant().plus(RETENTION);
      job.lock.unlock();
    }
  }

  ExtractionResult snapshot(Actor actor, UUID id) {
    if (id == null || !jobs.containsKey(id)) return null;
    var job = owned(actor, id);
    job.lock.lock();
    try {
      if (jobs.get(id) != job || !clock.instant().isBefore(job.expires)) throw missing();
      return new ExtractionResult(id, job.progress, extractor.analyzePages(job.pages, job.notices, true), job.geometry);
    } finally {
      job.lock.unlock();
    }
  }

  private void reviewPages(Actor actor, Job job, mailuo.workbench.business.contracts.port.out.ContractModel.Route route,
      List<Integer> pending, Map<Integer, String> completed, Consumer<ExtractionProgress> report) {
    try (var pdf = Loader.loadPDF(job.original.toFile())) {
      var renderer = new PDFRenderer(pdf);
      for (int index = 0; index < pending.size(); index++) {
        int page = pending.get(index);
        report.accept(job.progress.batch("vision", index + 1, pending.size(), List.of(page)));
        String revised;
        try {
          revised = vision.transcribe(actor, route, pdf, renderer, page, job.pages.getOrDefault(page, ""));
        } catch (IOException | IllegalStateException | IllegalArgumentException | tools.jackson.core.JacksonException failure) {
          if (Thread.currentThread().isInterrupted()) break;
          revised = null;
        }
        if (revised == null) continue;
        job.pages.put(page, revised);
        job.recovered.put(page, revised);
        completed.put(page, revised);
        var previous = job.progress;
        var failed = new TreeSet<>(previous.failedPages());
        var review = new TreeSet<>(previous.reviewPages());
        var reviewed = new TreeSet<>(previous.reviewedPages());
        int recognized = previous.recognizedPages() + (failed.remove(page) ? 1 : 0);
        review.remove(page);
        reviewed.add(page);
        job.progress = new ExtractionProgress("complete", previous.totalPages(), recognized, previous.batch(),
            previous.totalBatches(), previous.batchPages(), List.copyOf(failed), previous.blankPages(),
            List.copyOf(review), List.copyOf(reviewed));
      }
    } catch (IOException failure) {
      appendNotice(job, "视觉复核暂未读取原件，待复核页保留工作站识别结果。");
    }
  }

  private static void appendNotice(Job job, String notice) {
    if (!job.notices.contains(notice)) job.notices.add(notice);
  }

  void discard(Actor actor, UUID id) throws IOException {
    var job = jobs.get(id);
    if (job == null) return;
    if (!job.employee.equals(actor.employeeId())) throw missing();
    if (!job.lock.tryLock()) throw new IllegalStateException("这份合同正在重试，请等本批完成");
    try {
      Files.deleteIfExists(job.original);
      jobs.remove(id, job);
    } finally {
      job.lock.unlock();
    }
  }

  private Job owned(Actor actor, UUID id) {
    var job = jobs.get(id);
    if (job == null || !job.employee.equals(actor.employeeId())) throw missing();
    return job;
  }

  private void discardExpired() {
    var now = clock.instant();
    jobs.forEach((id, job) -> {
      if (!now.isBefore(job.expires)) discardIdle(id, job, now);
    });
  }

  private void discardIdle(UUID id, Job job, Instant cutoff) {
    if (!job.lock.tryLock()) return;
    try {
      if (cutoff.isBefore(job.expires)) return;
      Files.deleteIfExists(job.original);
      jobs.remove(id, job);
    } catch (IOException failure) {
      // An open or temporarily inaccessible file will be retried at the next sweep.
    } finally {
      job.lock.unlock();
    }
  }

  private static ExtractionProgress complete(ExtractionProgress progress) {
    return progress.batch("complete", progress.batch(), progress.totalBatches(), progress.batchPages());
  }

  private static IllegalArgumentException missing() {
    return new IllegalArgumentException("这份合同的临时识别记录不存在或已过期");
  }

  @Override public void close() {
    cleanup.shutdownNow();
    jobs.forEach((id, job) -> discardIdle(id, job, Instant.MAX));
  }
}
