package mailuo.workbench.ai.conversation.application;

import java.util.List;
import java.util.regex.Pattern;
import mailuo.workbench.ai.conversation.api.ResourceContext.Ref;
import mailuo.workbench.platform.identity.api.Actor;

/** Classifies the pilot intent and produces a server-side candidate. */
public final class PrepareTurn {
  public static final String AMOUNT_SOURCE = "PROJECT_CONTRACT_AMOUNT";
  private static final String AMOUNT = "(?:合同(?:的)?(?:总金额|金额|总价|造价|价款|签约价|价格|总额)|签约(?:金额|价款)|(?:合同)?签了多少钱)";
  private static final Pattern QUESTION = Pattern.compile(AMOUNT + "\\s*(?:是|为|有)?\\s*(?:多少(?:钱|元)?|几(?:万|元|块)|什么)?[呢呀啊吗？?。！!\\s]*$");
  private static final Pattern LEAD_IN = Pattern.compile("^(?:(?:请问|请帮我|帮我|我想知道|请|告诉我|查询|查一下|查|核对)[，、\\s]*)+");
  private static final Pattern PROJECT_SUFFIX = Pattern.compile("(?:这个|那个|该|这|那)项目$");

  public record Project(String id, String name) {}
  public record Amount(String projectId, String projectName, String contractId, String contractNumber,
                       long revision, String amount, String currency, String source) {
    public Ref reference() { return new Ref(AMOUNT_SOURCE, projectId + ":" + contractId); }
  }
  public record Candidate(String text, Amount amount, boolean explicitContract) {
    Candidate(String text) { this(text, null, false); }
  }

  public interface ContractAmounts {
    List<Project> findProjects(Actor actor, String name);
    Amount read(Actor actor, String projectId, String contractId);
  }

  private final ContractAmounts amounts;

  public PrepareTurn(ContractAmounts amounts) { this.amounts = amounts; }

  public boolean recognizes(String prompt) { return QUESTION.matcher(prompt).find(); }

  /** An empty result delegates to the existing local general Harness. */
  public Candidate prepare(Actor actor, String prompt, List<Ref> references) {
    var question = QUESTION.matcher(prompt);
    if (!question.find()) return null;
    String supplied = LEAD_IN.matcher(prompt.substring(0, question.start()).strip()).replaceFirst("")
        .replaceFirst("的$", "").strip();
    String name = PROJECT_SUFFIX.matcher(supplied).replaceFirst("").strip()
        .replaceFirst("^[《「“\"]", "").replaceFirst("[》」”\"]$", "").strip();
    if (name.matches("(?:项目|这个|那个|这|那)?")) name = "";
    var selected = references.stream().filter(ref -> "PROJECT".equals(ref.kind())).map(Ref::id).distinct().toList();
    var contracts = references.stream().filter(ref -> "CONTRACT".equals(ref.kind())).map(Ref::id).distinct().toList();
    if (contracts.size() > 1) return new Candidate("请只引用要核对金额的那一份合同。");
    String projectId;
    if (name.isEmpty()) {
      if (selected.size() != 1) return new Candidate("请补充项目全名，或在输入框引用一个项目。");
      projectId = selected.getFirst();
    } else {
      var projects = amounts.findProjects(actor, name);
      if (projects.isEmpty() && name.endsWith("项目")) projects = amounts.findProjects(actor, name.substring(0, name.length() - 2).strip());
      if (projects.isEmpty()) return new Candidate("当前可见范围内未找到匹配项目，请核对项目全名或引用项目。");
      var matches = projects.stream().filter(project -> selected.contains(project.id())).toList();
      if (projects.size() > 1 && matches.size() != 1)
        return new Candidate("找到同名项目。请在输入框引用要查询的具体项目，再问一次。");
      projectId = matches.size() == 1 ? matches.getFirst().id() : projects.getFirst().id();
    }
    var amount = amounts.read(actor, projectId, contracts.isEmpty() ? null : contracts.getFirst());
    return amount == null
        ? new Candidate("当前无法确定一份可查询的正式合同。请引用具体合同，或在项目里核对合同关联。")
        : new Candidate(null, amount, !contracts.isEmpty());
  }
}
