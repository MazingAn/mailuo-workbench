package mailuo.workbench.business.contracts.adapter.out.document;

import mailuo.workbench.business.contracts.application.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Font;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import mailuo.workbench.bootstrap.http.ContractIntakeController;
import mailuo.workbench.business.contracts.api.ContractIntake.ExtractionSource;
import mailuo.workbench.business.crm.api.CrmPositionAccess;
import mailuo.workbench.business.crm.api.CustomerCard;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.ResourceAccess;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.json.JsonMapper;

@EnabledIfEnvironmentVariable(named = "MAILUO_OCR_BENCHMARK", matches = "1")
class ContractOcrBenchmark {
  private final Font font = new Font("Microsoft YaHei", Font.PLAIN, 34);
  private final JsonMapper json = JsonMapper.builder().build();

  record Measurement(int pages, int recognized, int terms, double seconds, Double firstPageSeconds) {}

  @Test void compareCpuAndCuda(@TempDir Path root) throws Exception {
    var fixtures = List.of(makePdf(root.resolve("ordinary.pdf"), 1, 2, false),
        makePdf(root.resolve("dense.pdf"), 2, 2, true));
    for (String device : List.of("cpu", "cuda")) {
      try (var ocr = worker(device)) {
        var extractor = new ContractTextExtractor(ocr);
        var cold = measure(extractor, fixtures.getFirst());
        emit("cold", device, cold);
        for (var fixture : fixtures) emit(fixture.getFileName().toString(), device, measure(extractor, fixture));
      }
    }
  }

  @Test void fiveConcurrentContracts(@TempDir Path root) throws Exception {
    var fixtures = new ArrayList<Path>();
    for (int i = 1; i <= 5; i++) fixtures.add(makePdf(root.resolve("contract-" + i + ".pdf"), i, 100, false));
    try (var ocr = worker("cuda"); var tasks = Executors.newVirtualThreadPerTaskExecutor()) {
      var extractor = new ContractTextExtractor(ocr);
      emit("warmup", "cuda", measure(extractor, makePdf(root.resolve("warm.pdf"), 6, 1, false)));
      var startTogether = new CyclicBarrier(6);
      var results = new ArrayList<Future<Measurement>>();
      for (var fixture : fixtures) results.add(tasks.submit(() -> {
        startTogether.await();
        var result = measure(extractor, fixture);
        emit(fixture.getFileName().toString(), "cuda", result);
        return result;
      }));
      var start = System.nanoTime();
      startTogether.await();
      var all = new ArrayList<Measurement>();
      for (var result : results) all.add(result.get(30, TimeUnit.MINUTES));
      double seconds = elapsed(start);
      int recognized = all.stream().mapToInt(Measurement::recognized).sum();
      int terms = all.stream().mapToInt(Measurement::terms).sum();
      emit("five-document-load", "cuda", new Measurement(500, recognized, terms, seconds,
          all.stream().mapToDouble(Measurement::firstPageSeconds).max().orElseThrow()));
      assertEquals(500, recognized);
    }
  }

  @Test void fiveConcurrentUploads(@TempDir Path root) throws Exception {
    var payloads = new ArrayList<byte[]>();
    for (int i = 1; i <= 5; i++) {
      var file = makePdf(root.resolve("upload-" + i + ".pdf"), i, 100, false);
      var metadata = json.writeValueAsBytes(new ExtractionSource("qa-" + i, file.getFileName().toString(), false));
      byte[] pdf = Files.readAllBytes(file);
      payloads.add(ByteBuffer.allocate(Integer.BYTES + metadata.length + pdf.length)
          .putInt(metadata.length).put(metadata).put(pdf).array());
    }
    var ocr = worker("cuda");
    try (ocr; var intake = new ContractIntakeService(benchmarkAccess(), null, null, Clock.systemUTC(), new LocalContractDocuments(benchmarkAccess(), Clock.systemUTC(), ocr, null, null));
         var tasks = Executors.newVirtualThreadPerTaskExecutor()) {
      emit("upload-warmup", "cuda", measure(new ContractTextExtractor(ocr), makePdf(root.resolve("warm.pdf"), 6, 1, false)));
      var controller = new ContractIntakeController(intake, Actor::new, null, json);
      var mvc = MockMvcBuilders.standaloneSetup(controller).build();
      var startTogether = new CyclicBarrier(6);
      var results = new ArrayList<Future<Measurement>>();
      for (int i = 0; i < payloads.size(); i++) {
        final String actor = "qa-" + (i + 1);
        final byte[] body = payloads.get(i);
        results.add(tasks.submit(() -> {
          startTogether.await();
          var result = upload(mvc, actor, body);
          emit("upload-" + actor, "cuda", result);
          return result;
        }));
      }
      long start = System.nanoTime();
      startTogether.await();
      var all = new ArrayList<Measurement>();
      for (var result : results) all.add(result.get(30, TimeUnit.MINUTES));
      int recognized = all.stream().mapToInt(Measurement::recognized).sum();
      emit("five-user-uploads", "cuda", new Measurement(500, recognized, all.stream().mapToInt(Measurement::terms).sum(), elapsed(start), null));
      assertEquals(500, recognized);
    }
  }

  private Measurement upload(MockMvc mvc, String actor, byte[] body) throws Exception {
    long start = System.nanoTime();
    var pending = mvc.perform(MockMvcRequestBuilders.post("/api/v1/contracts/intake/extractions")
        .header("Authorization", "Bearer " + actor).contentType("application/octet-stream").content(body))
        .andExpect(MockMvcResultMatchers.request().asyncStarted()).andReturn();
    pending.getAsyncResult(TimeUnit.MINUTES.toMillis(30));
    var response = mvc.perform(MockMvcRequestBuilders.asyncDispatch(pending))
        .andExpect(MockMvcResultMatchers.status().isOk()).andReturn().getResponse();
    var event = response.getContentAsString(StandardCharsets.UTF_8).lines().map(json::readTree).reduce((first, second) -> second).orElseThrow();
    assertEquals("result", event.path("type").asText());
    var result = event.path("result");
    var progress = result.path("progress");
    int terms = (int) result.path("source").path("preview").path("content").path("payments").valueStream()
        .map(row -> row.path("source").asText().split(" ", 2)[0]).distinct().count();
    return new Measurement(progress.path("totalPages").asInt(), progress.path("recognizedPages").asInt(), terms, elapsed(start), null);
  }

  private static ContractManagement benchmarkAccess() {
    CrmPositionAccess positions = new CrmPositionAccess() {
      public Set<String> readableOrganizations(Actor actor) { return Set.of(actor.employeeId()); }
      public boolean canRead(Actor actor, String org) { return actor.employeeId().equals(org); }
      public boolean canMaintain(Actor actor, String org) { return canRead(actor, org); }
      public void requireMaintain(Actor actor, String org) { if (!canMaintain(actor, org)) throw new IllegalArgumentException("scope"); }
    };
    ResourceAccess access = new ResourceAccess() {
      public boolean permits(Actor actor, String action, String org, String person) { return actor.employeeId().equals(org); }
      public void require(Actor actor, String action, String org, String person) {
        if (!permits(actor, action, org, person)) throw new IllegalArgumentException("scope");
      }
    };
    return new ContractManagement(null, (actor, id) -> new CustomerCard(id, "压测客户", id, null, null, null, null, null, true, 1),
        positions, access, (actor, labels) -> true, null, null);
  }

  private ContractScanOcr worker(String device) {
    var python = System.getenv().getOrDefault(device.equals("cuda") ? "MAILUO_CONTRACT_OCR_CUDA_TEST_PYTHON" : "MAILUO_CONTRACT_OCR_CPU_TEST_PYTHON", "");
    var ocr = new ContractScanOcr(python, System.getenv().getOrDefault("MAILUO_CONTRACT_OCR_MODELS", ""), device, json);
    assertTrue(ocr.available(), "OCR runtime missing for " + device);
    return ocr;
  }

  private Measurement measure(ContractTextExtractor extractor, Path file) throws IOException {
    long start = System.nanoTime();
    var first = new double[] {0};
    var reading = extractor.readPdf(file, null, List.of(), progress -> {
      if (first[0] == 0 && progress.recognizedPages() > 0) first[0] = elapsed(start);
    });
    int terms = (int) reading.pages().values().stream().filter(text -> text.contains("验收") && text.contains("付款")).count();
    return new Measurement(reading.progress().totalPages(), reading.progress().recognizedPages(), terms, elapsed(start), first[0]);
  }

  private Path makePdf(Path file, int client, int pages, boolean dense) throws IOException {
    assertEquals(-1, font.canDisplayUpTo("合同验收付款"));
    try (var pdf = new PDDocument()) {
      var artwork = new HashMap<Integer, org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject>();
      for (int i = 1; i <= pages; i++) {
        int rows = dense ? 36 : 8 + i % 9;
        var page = new PDPage(PDRectangle.A4);
        pdf.addPage(page);
        var image = artwork.get(rows);
        if (image == null) {
          var pixels = new BufferedImage(1600, 2200, BufferedImage.TYPE_BYTE_GRAY);
          var graphics = pixels.createGraphics();
          try {
            graphics.setColor(Color.WHITE);
            graphics.fillRect(0, 0, pixels.getWidth(), pixels.getHeight());
            graphics.setColor(Color.BLACK);
            graphics.setFont(font);
            graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            graphics.drawString("测试合同及附件  QA-" + client + "-" + rows, 120, 145);
            for (int line = 1; line <= rows; line++) {
              graphics.drawString("第" + line + "条 设备由采购方验收，验收通过后30日内付款。", 120, 220 + 50 * line);
            }
          } finally {
            graphics.dispose();
          }
          image = LosslessFactory.createFromImage(pdf, pixels);
          artwork.put(rows, image);
        }
        try (var content = new PDPageContentStream(pdf, page)) {
          content.drawImage(image, 0, 0, page.getCropBox().getWidth(), page.getCropBox().getHeight());
        }
      }
      pdf.save(file.toFile());
    }
    return file;
  }

  private void emit(String fixture, String device, Measurement measurement) {
    System.out.println("OCR_BENCHMARK " + json.writeValueAsString(java.util.Map.of(
        "fixture", fixture, "device", device, "measurement", measurement)));
  }

  private static double elapsed(long start) {
    return (System.nanoTime() - start) / 1e9;
  }
}
