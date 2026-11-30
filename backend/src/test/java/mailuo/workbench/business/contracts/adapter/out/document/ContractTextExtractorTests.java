package mailuo.workbench.business.contracts.adapter.out.document;

import mailuo.workbench.business.contracts.application.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.awt.Color;
import java.awt.Font;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import mailuo.workbench.business.contracts.api.ContractIntake.AgentSource;
import mailuo.workbench.business.contracts.api.ContractIntake.TextBatch;
import mailuo.workbench.business.contracts.api.ContractIntake.ExtractionProgress;
import mailuo.workbench.business.contracts.api.ContractIntake.Schedule;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

class ContractTextExtractorTests {
  private final ContractTextExtractor extractor = new ContractTextExtractor();
  private ContractScanOcr testWorker;

  @AfterEach void closeWorker() {
    if (testWorker != null) testWorker.close();
  }

  @Test
  void sourceKeepsContractIdentityAndCitationWithoutUsingTheCurrentDate(@TempDir Path root) throws IOException {
    var text = """
        定制技术服务合同
        合同编号：QA-120
        签署日期：2025年9月8日
        第一条 服务内容为部署和验收。
        第二条 合同金额为人民币 1234.00 元，验收后 30 日内付款。
        """;
    var source = extractor.analyze("txt", Files.writeString(root.resolve("source.txt"), text), true);
    assertEquals("QA-120", source.preview().candidate().number());
    assertEquals("定制技术服务合同", source.preview().candidate().title());
    assertEquals("2025-09-08", source.preview().candidate().signedOn());
    assertEquals("1234", source.preview().content().amount());
    assertTrue(allText(source).contains("[第2行] 合同编号：QA-120"));
  }

  @Test
  void usesTheSpecificContractNameSplitAcrossOcrLines() {
    var preview = extractor.analyzePages(Map.of(
        1, "技术开发合同",
        2, "合同名称：生产调度系统项目技术开发告同",
        3, "合同名称\n生产调度系统项目技术开发合同\n合同编号：QA-203"), List.of(), false).preview();
    assertEquals("生产调度系统项目技术开发合同", preview.candidate().title());
    assertTrue(preview.evidence().stream().anyMatch(item -> item.field().equals("title") && item.source().equals("第3页")));
  }

  @Test
  void addsTheProjectNameOnceAndDoesNotUseTheTypeAsTheWholeTitle() {
    var titleOnly = extractor.analyzePages(Map.of(1, "技术开发（委托）合同"), List.of(), false).preview();
    assertNull(titleOnly.candidate().title());
    assertTrue(titleOnly.notices().stream().anyMatch(notice -> notice.contains("项目名称")));

    var separate = extractor.analyzePages(Map.of(1, "技术开发（委托）合同\n项目名称：仓储调度系统项目"),
        List.of(), false).preview();
    assertEquals("仓储调度系统项目技术开发（委托）合同", separate.candidate().title());
    assertEquals(2, separate.evidence().stream().filter(item -> item.field().equals("title")).count());

    var complete = extractor.analyzePages(Map.of(1, "项目名称：仓储调度系统项目\n合同名称：仓储调度系统技术开发合同"),
        List.of(), false).preview();
    assertEquals("仓储调度系统技术开发合同", complete.candidate().title());

    var irregular = extractor.analyzePages(Map.of(1, "合同名称：仓储调度系统二期"), List.of(), false).preview();
    assertEquals("仓储调度系统二期", irregular.candidate().title());
    assertFalse(irregular.evidence().stream().anyMatch(item -> item.field().equals("title")));
  }

  @Test
  void fillsTotalSigningDateAndMajorWorkFromScannedClauses() {
    var preview = extractor.analyzePages(Map.of(
        4, """
        系统整体调试与交付须在合同签订后6个月内完成。
        合同签订后六年结束运维服务。
        采取最终用户验收的验收方式。
        """,
        5, """
        合同总价款：人民币大写：壹佰玖拾贰万伍仟元整，小写：￥1,925,000.00元。
        甲方向乙方支付合同总金额的30%。
        单价：人民币25000元。
        """,
        8, "质保期为接收单位验收合格后6年。",
        18, "签订日期：021.6.8 签订日期：2021.6.8"), List.of(), true).preview();
    var content = preview.content();
    assertEquals("1925000", content.amount());
    assertEquals("CNY", content.currency());
    assertEquals("第5页", content.amountSource());
    assertEquals("2021-06-08", preview.candidate().signedOn());
    assertEquals("第18页", preview.candidate().signedSource());
    assertEquals(3, content.summary().lines().count());
    var schedule = ContractTimeline.calculate(new Schedule(preview.candidate().signedOn(), content.milestones(), content.payments()));
    assertTrue(schedule.milestones().stream().anyMatch(row -> "2021-12-08".equals(row.plannedOn())));
    assertTrue(schedule.milestones().stream().anyMatch(row -> "2027-06-08".equals(row.plannedOn())));
    var warranty = schedule.milestones().stream().filter(row -> row.text().startsWith("质保期")).findFirst().orElseThrow();
    assertNull(warranty.plannedOn());
    assertNull(warranty.actualOn());
    var acceptance = new mailuo.workbench.business.contracts.api.ContractIntake.Clause(
        "最终验收", null, null, null, "2022-03-08", "经办人确认", null, null);
    var withAcceptance = ContractTimeline.calculate(new Schedule(null, List.of(acceptance, warranty), List.of()));
    assertEquals("2028-03-08", withAcceptance.milestones().getLast().plannedOn());
  }

  @Test
  void conflictingIdentifiersNeedManualReviewAndSourceSizeIsBounded(@TempDir Path root) throws IOException {
    var text = new StringBuilder("合同编号：QA-121\n合同编号：QA-122\n");
    text.append("补充说明".repeat(9000)).append('\n');
    for (int i = 1; i <= 55; i++) text.append("支付第 ").append(i).append(" 期款项。\n");
    text.append("在现场进行最终验收。\n");
    var source = extractor.analyze("txt", Files.writeString(root.resolve("source.txt"), text), true);
    assertNull(source.preview().candidate().number());
    assertNull(source.preview().candidate().signedOn());
    assertTrue(source.batches().size() > 1);
    assertTrue(source.batches().stream().allMatch(batch -> batch.text().length() <= 24_000));
    assertTrue(source.batches().getLast().text().contains("在现场进行最终验收"));
    assertEquals(55, source.preview().content().payments().size());
    assertEquals("在现场进行最终验收", source.preview().content().milestones().getLast().text());
    assertFalse(source.preview().notices().isEmpty());
  }

  @Test
  @EnabledIfEnvironmentVariable(named = "MAILUO_CONTRACT_TEST_OCR", matches = "1")
  void realChineseOcrReadsTheLastPageOfALongContractAndReportsUnreadablePages(@TempDir Path root) throws IOException {
    var font = new Font("Microsoft YaHei", Font.PLAIN, 48);
    assumeTrue(font.canDisplayUpTo("工业控制技术服务合同") == -1, "Chinese test font missing");
    var ocr = testWorker = new ContractScanOcr(System.getenv().getOrDefault("MAILUO_CONTRACT_OCR_PYTHON", ""),
        System.getenv().getOrDefault("MAILUO_CONTRACT_OCR_MODELS", ""),
        System.getenv().getOrDefault("MAILUO_CONTRACT_TEST_OCR_DEVICE", "cpu"), JsonMapper.builder().build());
    assertTrue(ocr.available(), "OCR runtime or weights missing");
    var file = root.resolve("mixed.pdf");
    try (var pdf = new PDDocument()) {
      var typeface = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
      for (int index = 1; index < 211; index++) {
        var page = new PDPage();
        pdf.addPage(page);
        if (index >= 2 && index <= 9) continue;
        if (index == 174) {
          addFaintTerms(pdf, page, font);
          continue;
        }
        try (var content = new PDPageContentStream(pdf, page)) {
          content.beginText();
          content.setFont(typeface, 10);
          content.newLineAtOffset(50, 700);
          content.showText("Native text layer, attachment page " + index);
          for (int line = 0; line < 3; line++) {
            content.newLineAtOffset(0, -20);
            content.showText("This fixture is an attachment containing no payment instructions.");
          }
          content.endText();
        }
      }
      var scan = new PDPage();
      pdf.addPage(scan);
      var image = new BufferedImage(1500, 1940, BufferedImage.TYPE_INT_RGB);
      var graphics = image.createGraphics();
      try {
        graphics.setColor(Color.WHITE);
        graphics.fillRect(0, 0, image.getWidth(), image.getHeight());
        graphics.setColor(new Color(20, 20, 20));
        graphics.setFont(font);
        graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        graphics.drawString("工业控制技术服务合同", 120, 200);
        graphics.drawString("合同编号：QA-OCR-26", 120, 320);
        graphics.drawString("签署日期：2026年11月20日", 120, 420);
        graphics.drawString("第一条 技术要求为工业控制系统调试。", 120, 540);
        graphics.drawString("第二条合同金额为人民币12860元。", 120, 640);
        graphics.drawString("第三条 验收须通过现场联调。", 120, 760);
        graphics.drawString("第四条 验收通过后 30 日内付款。", 120, 860);
      } finally {
        graphics.dispose();
      }
      try (var content = new PDPageContentStream(pdf, scan)) {
        content.drawImage(LosslessFactory.createFromImage(pdf, image), 0, 0, scan.getCropBox().getWidth(), scan.getCropBox().getHeight());
      }
      pdf.save(file.toFile());
    }
    var extractor = new ContractTextExtractor(ocr);
    var events = new ArrayList<ExtractionProgress>();
    var reading = extractor.readPdf(file, null, List.of(), events::add);
    var geometry = reading.ocrPages().get(211);
    assertTrue(geometry.width() > 1000 && geometry.height() > 1000);
    assertTrue(geometry.regions().stream().anyMatch(region -> region.text().contains("12860") && !region.polygons().isEmpty()));
    assertTrue(geometry.regions().stream().flatMap(region -> region.polygons().stream()).flatMap(List::stream)
        .flatMap(List::stream).allMatch(value -> value >= 0 && value <= 1));
    var source = extractor.analyzePages(reading.pages(), reading.notices(), true);
    assertTrue(source.batches().size() > 1);
    assertTrue(source.batches().getFirst().text().startsWith("[第1页] Native text layer"));
    var appendix = source.batches().getLast().text();
    assertTrue(appendix.contains("[第211页] 工业控制技术服务合同"), appendix);
    assertEquals("QA-OCR-26", source.preview().candidate().number(), appendix);
    assertEquals("2026-11-20", source.preview().candidate().signedOn(), appendix);
    assertEquals("12860", source.preview().content().amount(), appendix);
    assertTrue(source.preview().content().technicalExcerpt().contains("工业控制系统调试"), appendix);
    assertTrue(source.preview().content().payments().stream()
        .anyMatch(clause -> clause.source().contains("第211页") && clause.text().contains("付款") && clause.due() != null
            && "验收通过后30日内".equals(clause.due().replace(" ", ""))), appendix);
    assertTrue(source.preview().content().milestones().stream().anyMatch(clause -> clause.text().contains("现场联调")), appendix);
    assertTrue(source.preview().notices().stream().anyMatch(note -> note.contains("OCR 识别 1 页")));
    assertTrue(source.preview().notices().stream().anyMatch(note -> note.contains("174") && note.contains("未取得可用 OCR 文字")));
    assertTrue(events.stream().anyMatch(event -> event.phase().equals("ocr") && event.batch() == 1 && event.totalBatches() == 2));
    assertTrue(events.stream().anyMatch(event -> event.batch() == 2 && event.failedPages().contains(174)));
    assertEquals(202, reading.progress().recognizedPages());
    assertEquals(211, reading.progress().totalPages());
    assertEquals(List.of(2, 3, 4, 5, 6, 7, 8, 9), reading.progress().blankPages());
    assertTrue(reading.progress().reviewPages().contains(211));

    var retryEvents = new ArrayList<ExtractionProgress>();
    var retry = extractor.readPdfWithProgress(file, List.of(174), reading.progress(), retryEvents::add);
    assertFalse(retryEvents.isEmpty());
    assertTrue(retryEvents.stream().allMatch(event -> event.phase().equals("ocr") && event.batchPages().equals(List.of(174))));
    assertEquals(203, retry.progress().recognizedPages());
    assertFalse(retry.progress().failedPages().contains(174));
    assertEquals(reading.progress().blankPages(), retry.progress().blankPages());
    assertEquals(java.util.Set.of(174), retry.pages().keySet());
    assertEquals(java.util.Set.of(174), retry.ocrPages().keySet());
    assertFalse(retry.ocrPages().get(174).regions().isEmpty());
    var delta = extractor.analyzePages(retry.pages(), retry.notices(), true);
    assertTrue(delta.preview().content().payments().stream().anyMatch(clause -> clause.text().contains("尾款")));
  }

  private static String allText(AgentSource source) {
    return source.batches().stream().map(TextBatch::text).collect(Collectors.joining());
  }

  private static void addFaintTerms(PDDocument pdf, PDPage page, Font font) throws IOException {
    var image = new BufferedImage(1500, 1940, BufferedImage.TYPE_INT_RGB);
    var graphics = image.createGraphics();
    try {
      graphics.setColor(Color.WHITE);
      graphics.fillRect(0, 0, image.getWidth(), image.getHeight());
      graphics.setColor(new Color(247, 247, 247));
      graphics.setFont(font);
      graphics.drawString("第五条尾款于验收后10日内支付。", 120, 260);
    } finally {
      graphics.dispose();
    }
    try (var content = new PDPageContentStream(pdf, page)) {
      content.drawImage(LosslessFactory.createFromImage(pdf, image), 0, 0, page.getCropBox().getWidth(), page.getCropBox().getHeight());
    }
  }
}
