package mailuo.workbench.business.contracts.adapter.out.document;

import java.util.List;
import java.util.Map;
import mailuo.workbench.business.contracts.api.ContractIntake.AgentSource;

public final class DocumentFixtures {
  private DocumentFixtures() {}
  public static AgentSource analyzePages(Map<Integer, String> pages, List<String> notices, boolean includeText) {
    return new ContractTextExtractor().analyzePages(pages, notices, includeText);
  }
}
