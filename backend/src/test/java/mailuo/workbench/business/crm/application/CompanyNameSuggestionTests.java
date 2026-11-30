package mailuo.workbench.business.crm.application;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import mailuo.workbench.business.crm.api.CustomerDirectory.CompanyMatch;
import org.junit.jupiter.api.Test;

class CompanyNameSuggestionTests {
  @Test
  void ranksAnOcrVariantAndAnExactAliasWithoutGuessingBetweenTies() {
    var correct = new CompanyMatch("correct", "华南工业技术研究院有限公司", List.of("华工院"));
    var distant = new CompanyMatch("distant", "华北日用品有限公司", List.of());
    var scan = new CompanyNameSuggestion(List.of("华南工亚技术研究院"));
    scan.consider(distant);
    scan.consider(correct);
    assertEquals(correct, scan.best().orElseThrow());
    var wrongSuffix = new CompanyNameSuggestion(List.of("样本设备公同"));
    var equipment = new CompanyMatch("equipment", "样本设备公司", List.of());
    wrongSuffix.consider(equipment);
    assertEquals(equipment, wrongSuffix.best().orElseThrow());

    var alias = new CompanyNameSuggestion(List.of("华 工 院"));
    alias.consider(correct);
    assertEquals(correct, alias.best().orElseThrow());
    alias.consider(new CompanyMatch("collision", "华南工业材料研究院", List.of("华工院")));
    assertTrue(alias.best().isEmpty());

    var weak = new CompanyNameSuggestion(List.of("某机构"));
    weak.consider(correct);
    weak.consider(distant);
    assertTrue(weak.best().isEmpty());
  }
}
