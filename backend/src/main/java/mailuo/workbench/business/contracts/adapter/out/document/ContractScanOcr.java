package mailuo.workbench.business.contracts.adapter.out.document;


import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.io.BufferedReader;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import tools.jackson.databind.json.JsonMapper;

/** One resident inference process per workstation, with a bounded raster queue shared by documents. */
public final class ContractScanOcr implements AutoCloseable {
  private static final int BATCH_PAGES = 8;
  private static final int PREFETCH_PER_DOCUMENT = 2;
  private static final Set<String> PROCESS_ENV = Set.of("path", "systemroot", "windir", "temp", "tmp", "lang", "lc_all");
  private static final List<String> WEIGHTS = List.of("ch_PP-OCRv5_det_server.onnx",
      "ch_PP-OCRv5_rec_server.onnx", "ch_PP-LCNet_x1_0_textline_ori_cls_server.onnx");
  private static final String CPU_PYTHON = "E:/AI/tools/mailuo-contract-ocr/venv/Scripts/python.exe";
  private static final String CUDA_PYTHON = "E:/AI/tools/mailuo-contract-ocr/venv-cuda/Scripts/python.exe";
  private final Path python;
  private final Path models;
  private final String device;
  private final JsonMapper json;
  private final Semaphore rasterSlots = new Semaphore(4, true);
  private final ExecutorService inference = Executors.newSingleThreadExecutor(Thread.ofVirtual().name("mailuo-ocr-inference").factory());
  private volatile Worker worker;
  private volatile boolean closed;
  private long retryStartupAfter;

  public ContractScanOcr(String python, String models, JsonMapper json) {
    this(python, models, "cpu", json);
  }

  public ContractScanOcr(String python, String models, String device, JsonMapper json) {
    var mode = device.strip().toLowerCase(Locale.ROOT);
    if (!Set.of("auto", "cpu", "cuda").contains(mode)) throw new IllegalArgumentException("合同 OCR 设备应为 auto、cpu 或 cuda");
    var defaultCuda = localPath("", CUDA_PYTHON);
    this.device = mode.equals("auto") ? (defaultCuda != null && Files.isRegularFile(defaultCuda) ? "cuda" : "cpu") : mode;
    this.python = localPath(python, this.device.equals("cuda") ? CUDA_PYTHON : CPU_PYTHON);
    this.models = localPath(models, "E:/AI/models/Mailuo/ocr/pp-ocrv5-server");
    this.json = json;
  }

  private static Path localPath(String configured, String windowsDefault) {
    if (!configured.isBlank()) return Path.of(configured).toAbsolutePath().normalize();
    return System.getProperty("os.name").startsWith("Windows") ? Path.of(windowsDefault) : null;
  }

  boolean available() {
    return !closed && python != null && Files.isRegularFile(python) && models != null
        && WEIGHTS.stream().allMatch(name -> Files.isRegularFile(models.resolve(name)));
  }

  /** Reads a supplied document page through the existing resident OCR worker. */
  public List<String> readPage(PDDocument document,int page) {
    if (!available()) throw new IllegalStateException("本机文字识别引擎未就绪");
    var lines = new ArrayList<String>();
    scan(document,List.of(page),false,ignored -> {},(number,result) -> {
      if (result != null && !result.lowConfidence()) lines.addAll(result.lines());
    });
    return List.copyOf(lines);
  }

  record ScanPage(int page, List<String> lines, boolean lowConfidence, boolean blank,
                  mailuo.workbench.business.contracts.api.ContractIntake.OcrPage geometry) {}
  record Batch(int number, int total, List<Integer> pages) {}
  private record Raster(int width, int height, byte[] bgr) {}
  private record PendingPage(int page, Future<ScanPage> result) {}

  void scan(PDDocument pdf, List<Integer> pages, boolean enhanced,
      Consumer<Batch> onBatch, BiConsumer<Integer, ScanPage> onPage) {
    var renderer = new PDFRenderer(pdf);
    renderer.setSubsamplingAllowed(!enhanced);
    int total = Math.ceilDiv(pages.size(), BATCH_PAGES);
    var pending = new ArrayDeque<PendingPage>();
    try {
      for (int start = 0; start < pages.size(); start += BATCH_PAGES) {
        var batch = pages.subList(start, Math.min(start + BATCH_PAGES, pages.size()));
        var status = new Batch(start / BATCH_PAGES + 1, total, batch);
        Runnable heartbeat = () -> onBatch.accept(status);
        heartbeat.run();
        for (int page : batch) {
          if (pending.size() == PREFETCH_PER_DOCUMENT) publish(pending.removeFirst(), onPage, heartbeat);
          pending.addLast(queuePage(pdf, renderer, page, enhanced, heartbeat));
        }
        while (!pending.isEmpty()) publish(pending.removeFirst(), onPage, heartbeat);
      }
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      // Already queued pages release their raster slots when their worker exits.
    }
  }

  private PendingPage queuePage(PDDocument pdf, PDFRenderer renderer, int page, boolean enhanced, Runnable heartbeat)
      throws InterruptedException {
    while (!rasterSlots.tryAcquire(15, TimeUnit.SECONDS)) {
      if (closed) throw new IllegalStateException("合同 OCR 服务已关闭");
      heartbeat.run();
    }
    boolean queued = false;
    try {
      Raster raster = render(pdf, renderer, page, enhanced);
      var future = inference.submit(() -> {
        try {
          return recognize(page, raster, enhanced);
        } finally {
          rasterSlots.release();
        }
      });
      queued = true;
      return new PendingPage(page, future);
    } catch (IOException | RuntimeException failure) {
      if (failure instanceof RejectedExecutionException) throw new IllegalStateException("合同 OCR 服务已关闭");
      return new PendingPage(page, java.util.concurrent.CompletableFuture.completedFuture(null));
    } finally {
      if (!queued) rasterSlots.release();
    }
  }

  private static void publish(PendingPage pending, BiConsumer<Integer, ScanPage> onPage, Runnable heartbeat)
      throws InterruptedException {
    while (true) {
      try {
        onPage.accept(pending.page(), pending.result().get(15, TimeUnit.SECONDS));
        return;
      } catch (TimeoutException waiting) {
        heartbeat.run();
      } catch (ExecutionException failure) {
        if (failure.getCause() instanceof IllegalStateException unavailable) throw unavailable;
        onPage.accept(pending.page(), null);
        return;
      } catch (CancellationException stopped) {
        throw new IllegalStateException("合同 OCR 服务已关闭");
      }
    }
  }

  private ScanPage recognize(int page, Raster raster, boolean enhanced) throws IOException, InterruptedException {
    if (closed) throw new IllegalStateException("合同 OCR 服务已关闭");
    var current = worker;
    if (current == null) {
      if (retryStartupAfter != 0 && System.nanoTime() < retryStartupAfter)
        throw new IllegalStateException("合同 OCR 推理进程启动失败，请检查 " + device.toUpperCase(Locale.ROOT) + " 环境");
      try {
        current = new Worker();
        worker = current;
      } catch (IOException failure) {
        retryStartupAfter = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        throw new IllegalStateException("合同 OCR 推理进程启动失败，请检查 " + device.toUpperCase(Locale.ROOT) + " 环境", failure);
      }
    }
    if (closed) {
      current.close();
      throw new IllegalStateException("合同 OCR 服务已关闭");
    }
    try {
      var result = current.page(page, raster, enhanced);
      if (result != null && result.lines().stream().noneMatch(line -> line.codePoints().anyMatch(Character::isLetterOrDigit))
          && probablyBlank(raster)) return new ScanPage(page, List.of(), false, true,
              new mailuo.workbench.business.contracts.api.ContractIntake.OcrPage(page, raster.width(), raster.height(), List.of()));
      return result;
    } catch (IOException | InterruptedException failure) {
      current.close();
      worker = null;
      throw failure;
    }
  }

  private static boolean probablyBlank(Raster raster) {
    int width = raster.width(), height = raster.height();
    int marginX = width / 32, marginY = height / 32;
    int[] marks = new int[256];
    int[] faintEdges = new int[256];
    int[] samples = new int[256];
    byte[] pixels = raster.bgr();
    for (int y = 0; y < height; y += 3) for (int x = 0; x < width; x += 3) {
      int offset = (y * width + x) * 3;
      int blue = pixels[offset] & 255, green = pixels[offset + 1] & 255, red = pixels[offset + 2] & 255;
      int high = Math.max(red, Math.max(green, blue)), low = Math.min(red, Math.min(green, blue));
      // Coloured stamps or handwriting can extend into the margins.
      if (high - low > 35 && low < 190) return false;
      if (x < marginX || x >= width - marginX || y < marginY || y >= height - marginY) continue;
      int tile = y * 16 / height * 16 + x * 16 / width;
      samples[tile]++;
      if (low < 185) marks[tile]++;
      if (low >= 225 && x + 3 < width && y + 3 < height) {
        int right = pixels[offset + 9] & 255;
        int below = pixels[offset + width * 9] & 255;
        if (Math.abs(blue - right) >= 6 || Math.abs(blue - below) >= 6) faintEdges[tile]++;
      }
    }
    for (int i = 0; i < marks.length; i++) {
      if (marks[i] > samples[i] * 0.01 || faintEdges[i] > samples[i] * 0.035) return false;
    }
    return true;
  }

  private static Raster render(PDDocument pdf, PDFRenderer renderer, int page, boolean enhanced) throws IOException {
    var box = pdf.getPage(page - 1).getCropBox();
    float dpi = Math.min(enhanced ? 330 : 260, 72f * (enhanced ? 4000 : 3600) / Math.max(box.getWidth(), box.getHeight()));
    var image = renderer.renderImageWithDPI(page - 1, dpi, ImageType.RGB);
    var bgr = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_3BYTE_BGR);
    var graphics = bgr.createGraphics();
    try {
      graphics.drawImage(image, 0, 0, null);
      return new Raster(bgr.getWidth(), bgr.getHeight(), ((DataBufferByte) bgr.getRaster().getDataBuffer()).getData());
    } finally {
      graphics.dispose();
      image.flush();
      bgr.flush();
    }
  }

  private final class Worker implements AutoCloseable {
    private final Process process;
    private final Path script;
    private final DataOutputStream input;
    private final LinkedBlockingQueue<String> output = new LinkedBlockingQueue<>();

    private Worker() throws IOException, InterruptedException {
      script = Files.createTempFile("mailuo-ocr-worker-", ".py");
      try {
        try (var source = ContractScanOcr.class.getResourceAsStream("/contracts/recognize_scan.py")) {
          if (source == null) throw new IOException("OCR worker missing");
          Files.copy(source, script, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
        var builder = new ProcessBuilder(python.toString(), "-I", "-u", script.toString(), "--stdio", models.toString(), device);
        builder.environment().keySet().removeIf(key -> !PROCESS_ENV.contains(key.toLowerCase(Locale.ROOT)));
        process = builder.redirectError(ProcessBuilder.Redirect.DISCARD).start();
      } catch (IOException | RuntimeException failure) {
        Files.deleteIfExists(script);
        throw failure;
      }
      input = new DataOutputStream(process.getOutputStream());
      Thread.startVirtualThread(this::readOutput);
      try {
        var ready = receive(90);
        if (!ready.path("type").asText().equals("ready")) throw new IOException("OCR worker not ready");
      } catch (IOException | InterruptedException failure) {
        close();
        throw failure;
      }
    }

    private void readOutput() {
      try (var reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
        for (String line; (line = reader.readLine()) != null;) output.add(line);
      } catch (IOException closedStream) {
        // Process closure is reported to the current page request below.
      } finally {
        output.add("");
      }
    }

    private tools.jackson.databind.JsonNode receive(long seconds) throws IOException, InterruptedException {
      var line = output.poll(seconds, TimeUnit.SECONDS);
      if (line == null || line.isEmpty()) throw new IOException("OCR worker exited or timed out");
      try {
        return json.readTree(line);
      } catch (tools.jackson.core.JacksonException invalid) {
        throw new IOException("invalid OCR worker response", invalid);
      }
    }

    private ScanPage page(int page, Raster raster, boolean enhanced) throws IOException, InterruptedException {
      byte[] header = json.writeValueAsBytes(Map.of("page", page, "width", raster.width(), "height", raster.height(), "enhanced", enhanced));
      input.writeInt(header.length);
      input.write(header);
      input.write(raster.bgr());
      input.flush();
      var result = receive(180);
      if (result.path("page").asInt() != page) throw new IOException("OCR worker page mismatch");
      if (result.path("type").asText().equals("error")) return null;
      var lines = result.path("lines").valueStream().map(node -> node.asText()).toList();
      var regions = result.path("regions").valueStream().map(node -> json.treeToValue(node,
          mailuo.workbench.business.contracts.api.ContractIntake.OcrRegion.class)).toList();
      return new ScanPage(page, lines, result.path("lowConfidence").asBoolean(), false,
          new mailuo.workbench.business.contracts.api.ContractIntake.OcrPage(page, raster.width(), raster.height(), regions));
    }

    @Override public void close() {
      if (process.isAlive()) process.destroyForcibly().onExit().join();
      try { Files.deleteIfExists(script); } catch (IOException ignored) { }
    }
  }

  @Override public void close() {
    closed = true;
    for (Runnable task : inference.shutdownNow()) {
      if (task instanceof Future<?> pending) pending.cancel(false);
      rasterSlots.release();
    }
    var live = worker;
    if (live != null) live.close();
  }
}
