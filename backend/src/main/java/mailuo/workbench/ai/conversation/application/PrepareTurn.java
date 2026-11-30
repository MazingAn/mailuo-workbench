package mailuo.workbench.ai.conversation.application;

import java.util.List;
import java.util.Map;
import mailuo.workbench.ai.conversation.domain.ActionDraft;
import mailuo.workbench.ai.conversation.api.ResourceContext.Label;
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
  public record Candidate(String text, Amount amount, boolean explicitContract, DirectoryQuestion directory, String awaitingCapability, List<Ref> sources, List<Candidate> parts, boolean singleLine, ActionDraft draft, EmployeeSelection employeeSelection, List<Ref> targetEvidence) {
    Candidate requiring(List<Ref> proof) {
      return new Candidate(text,amount,explicitContract,directory,awaitingCapability,sources,parts,singleLine,draft,employeeSelection,List.copyOf(proof));
    }
    public Candidate(String text, Amount amount, boolean explicitContract, DirectoryQuestion directory, String awaitingCapability,
                     List<Ref> sources, List<Candidate> parts, boolean singleLine, ActionDraft draft) {
      this(text, amount, explicitContract, directory, awaitingCapability, sources, parts, singleLine, draft, null,List.of());
    }
    Candidate(EmployeeSelection selection) { this(null, null, false, null, null, List.of(), List.of(), false, null, selection,List.of()); }
    Candidate(String text, Amount amount, boolean explicitContract, DirectoryQuestion directory, String awaitingCapability, List<Ref> sources) {
      this(text, amount, explicitContract, directory, awaitingCapability, sources, List.of(), false, null);
    }
    static Candidate batch(List<Candidate> parts, boolean singleLine) {
      if (parts.size() < 2 || parts.size() > TurnIntent.MAX_STEPS) throw new IllegalArgumentException("查询数量无效");
      return new Candidate(null, null, false, null, null, List.of(), List.copyOf(parts), singleLine, null);
    }
    static Candidate linkContract(Label contract) {
      var draft = new ActionDraft(ActionDraft.CONTRACT_PROJECT,
          Map.of("contractId", contract.reference().id(), "contractTitle", contract.title()));
      return new Candidate("请核对《" + contract.title() + "》的项目关联。", null, false, null, null,
          List.of(contract.reference()), List.of(), false, draft);
    }
    Candidate(String text) { this(text, null, false, null, null, List.of()); }
    static Candidate awaiting(String text, TurnIntent.Capability capability) {
      return new Candidate(text, null, false, null, capability.id(), List.of());
    }
    Candidate(DirectoryQuestion question) { this(null, null, false, question, null, List.of()); }
  }

  public interface ContractAmounts {
    List<Project> findProjects(Actor actor, String name);
    Amount read(Actor actor, String projectId, String contractId);
  }

  private final ContractAmounts amounts;

  public PrepareTurn(ContractAmounts amounts) { this.amounts = amounts; }

  public boolean recognizes(String prompt) {
    if (TurnPlanner.quotedTask(prompt) || !singleReadRequest(prompt)) return false;
    if (DirectoryQuestion.parse(prompt) != null) return true;
    var suffix = QUESTION.matcher(prompt);
    if (!suffix.find()) return false;
    String subject = LEAD_IN.matcher(prompt.substring(0, suffix.start()).strip()).replaceFirst("").strip();
    return subject.matches("(?:的?|(?:这个|那个|该)?项目的?|[《「“][^》」”]{1,100}[》」”](?:项目)?的?|[\\p{L}0-9·_-]{1,68}项目的?)");
  }

  private static boolean singleReadRequest(String prompt) {
    // A mixed instruction or reported speech needs semantic classification even when its last clause is a familiar question.
    return !prompt.matches("(?s).*(?:然后|再(?:告诉|查|帮|问)|顺便|同时|改为|改成|更换|修改|任命|改写|翻译|复述|转述|假设|举例|写(?:信|封|邮件|一段)|整理成|不查询|别查|不要查|以下问题|[；;]).*");
  }

  /** An empty result delegates to the existing local general Harness. */
  public Candidate prepare(Actor actor, String prompt, List<Ref> references) {
    var directory = DirectoryQuestion.parse(prompt);
    if (directory != null) return new Candidate(directory);
    var question = QUESTION.matcher(prompt);
    if (!question.find()) return null;
    String supplied = LEAD_IN.matcher(prompt.substring(0, question.start()).strip()).replaceFirst("")
        .replaceFirst("的$", "").strip();
    String name = PROJECT_SUFFIX.matcher(supplied).replaceFirst("").strip()
        .replaceFirst("^[《「“\"]", "").replaceFirst("[》」”\"]$", "").strip();
    if (name.matches("(?:项目|这个|那个|这|那)?")) name = "";
    return amount(actor, name, references);
  }

  Candidate amount(Actor actor, String name, List<Ref> references) {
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
        : new Candidate(null, amount, !contracts.isEmpty(), null, null, List.of());
  }
}
