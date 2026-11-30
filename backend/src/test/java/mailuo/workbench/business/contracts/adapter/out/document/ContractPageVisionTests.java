package mailuo.workbench.business.contracts.adapter.out.document;

import mailuo.workbench.business.contracts.application.*;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import mailuo.workbench.business.contracts.api.ContractIntake.ExtractionProgress;
import mailuo.workbench.business.contracts.port.out.ContractModel;
import mailuo.workbench.business.crm.api.CrmPositionAccess;
import mailuo.workbench.business.crm.api.CustomerCard;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.ResourceAccess;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

class ContractPageVisionTests {
  @Test
  void retriesOnlyTheRequestedPageAndKeepsTheRestInTheSnapshot(@TempDir Path root) throws Exception {
    var rendered = new ArrayList<String>();
    var vision = new ContractPageVision(new ContractModel() {
      private final Route route = new Route("test-vision", "视觉测试");
      @Override public Route route(Actor actor) { return route; }
      @Override public Optional<Route> visionRoute(Actor actor) { return Optional.of(route); }
      @Override public String complete(Actor actor, Route route, String system, String input) { throw new AssertionError(); }
      @Override public String transcribe(Actor actor, Route route, String system, String input, byte[] jpeg) {
        assertTrue(system.contains("表格"));
        assertEquals(0xff, jpeg[0] & 0xff);
        assertEquals(0xd8, jpeg[1] & 0xff);
        rendered.add(input);
        return """
            {"lines":["签订日期：2026年1月31日","签订后两个月内交付"]}
            """;
      }
    }, JsonMapper.builder().build());
    var file = root.resolve("sample.pdf");
    try (var pdf = new PDDocument()) {
      for (int page = 1; page <= 3; page++) pdf.addPage(new PDPage());
      pdf.save(file.toFile());
    }
    var progression = new ArrayList<ExtractionProgress>();
    var employee = new Actor("fixture-employee");
    try (var jobs = new ContractExtractionJobs(management(), new ContractTextExtractor(), Clock.systemUTC(), vision)) {
      var original = jobs.start(employee, "customer", "pdf", file, true, true, progression::add);
      assertEquals(List.of(1, 2, 3), original.progress().failedPages());
      assertTrue(original.progress().reviewPages().isEmpty());
      var result = jobs.review(employee, "customer", original, List.of(3), progression::add);
      assertEquals(List.of("请逐行转录第 3 页。"), rendered);
      assertEquals(List.of(1, 2), result.progress().failedPages());
      assertEquals(List.of(3), result.progress().reviewedPages());
      assertEquals("2026-01-31", result.source().preview().candidate().signedOn());
      assertTrue(progression.stream().anyMatch(item -> item.phase().equals("vision") && item.batchPages().equals(List.of(3))));
      assertEquals("第3页", jobs.snapshot(employee, original.retryId()).source().batches().getFirst().firstSource());
    }
  }

  private static ContractManagement management() {
    var positions = new CrmPositionAccess() {
      @Override public Set<String> readableOrganizations(Actor actor) { return Set.of("sales"); }
      @Override public boolean canRead(Actor actor, String org) { return "sales".equals(org); }
      @Override public boolean canMaintain(Actor actor, String org) { return canRead(actor, org); }
      @Override public void requireMaintain(Actor actor, String org) { assertTrue(canMaintain(actor, org)); }
    };
    var access = new ResourceAccess() {
      @Override public boolean permits(Actor actor, String action, String org, String person) { return "sales".equals(org); }
      @Override public void require(Actor actor, String action, String org, String person) { assertTrue(permits(actor, action, org, person)); }
    };
    return new ContractManagement(null, (actor, id) -> new CustomerCard(id, "测试客户", "sales", null, null, null,
        null, null, true, 1), positions, access, (actor, labels) -> true, null, null);
  }
}
