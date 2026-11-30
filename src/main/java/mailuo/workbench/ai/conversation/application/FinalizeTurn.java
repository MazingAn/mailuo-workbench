package mailuo.workbench.ai.conversation.application;

import java.util.List;
import mailuo.workbench.ai.conversation.api.ResourceContext.Ref;
import mailuo.workbench.ai.conversation.application.PrepareTurn.Candidate;
import mailuo.workbench.ai.conversation.application.PrepareTurn.ContractAmounts;
import mailuo.workbench.ai.conversation.domain.AgentConversation.Turn;
import mailuo.workbench.platform.identity.api.AccessDenied;
import mailuo.workbench.platform.identity.api.Actor;

/** Ordinary and scoped conversations use the same final authorization and evidence projection. */
public final class FinalizeTurn {
  public record Verified(String text, List<Ref> references, String issue, boolean exactEmployeeMiss) {
    Verified(String text,List<Ref> references,String issue) { this(text,references,issue,false); }
    Verified(String text,List<Ref> references) { this(text,references,null); }
  }
  private static final class ChangedEvidence extends IllegalStateException {
    private ChangedEvidence(String reason) { super(reason); }
  }
  private final ContractAmounts amounts;
  private final AgentConversations conversations;
  private final DirectoryQuestion.Answers directory;
  private final ResourceContexts resources;
  private final List<DirectoryQuestion.EmployeeHint> employeeHints;

  public FinalizeTurn(ContractAmounts amounts, AgentConversations conversations, DirectoryQuestion.Answers directory, ResourceContexts resources) {
    this(amounts, conversations, directory, resources, List.of());
  }

  private FinalizeTurn(ContractAmounts amounts, AgentConversations conversations, DirectoryQuestion.Answers directory,
                       ResourceContexts resources, List<DirectoryQuestion.EmployeeHint> employeeHints) {
    this.employeeHints = employeeHints;
    this.resources = resources;
    this.directory = directory;
    this.amounts = amounts;
    this.conversations = conversations;
  }

  FinalizeTurn withEmployeeHints(List<DirectoryQuestion.EmployeeHint> hints) {
    return hints.isEmpty() ? this : new FinalizeTurn(amounts, conversations, directory, resources, List.copyOf(hints));
  }

  boolean hasExactEmployee(Actor actor, String term) {
    try { return !directory.resolveQuestion(actor, DirectoryQuestion.person(term)).exactMiss(); }
    catch (RuntimeException unavailable) { return false; }
  }

  boolean matchesDepartment(Actor actor, String literal) {
    return directory != null && directory.matchesDepartment(actor, literal);
  }

  List<DirectoryQuestion.EmployeeOption> employeeOptions(Actor actor, Turn last) {
    return EmployeeSelection.active(last) ? EmployeeSelection.offered(actor, directory, last.references()) : List.of();
  }
  ContextTargets targets() { return new ContextTargets(resources, directory); }

  String missingEmployee(Actor actor, TurnPlanner.Route route, String clause) {
    var query = route.candidate() == null ? null : route.candidate().directory();
    if (query == null || query.kind() != DirectoryQuestion.Kind.PERSON || !clause.contains(query.subject())) return null;
    try { return directory.resolveQuestion(actor, query).exactMiss() ? query.subject() : null; }
    catch (AccessDenied denied) { return null; }
    catch (RuntimeException unavailable) {
      // Phonetic suggestions are optional. An unavailable reader is handled per item during publication.
      org.slf4j.LoggerFactory.getLogger(FinalizeTurn.class).warn("Employee hint preparation unavailable ({})", unavailable.getClass().getSimpleName());
      return null;
    }
  }
  public Verified verify(Actor actor, Candidate candidate) {
    if (!candidate.targetEvidence().isEmpty() && !authorized(actor,candidate.targetEvidence()))
      return new Verified("用于确定查询对象的依据已变化，请重新核对。", List.of(), "UNAVAILABLE");
    var answer = verifyContent(actor,candidate);
    if (candidate.targetEvidence().isEmpty() || answer.issue() != null) return answer;
    var refs = new java.util.LinkedHashSet<>(answer.references());
    refs.addAll(candidate.targetEvidence());
    return new Verified(answer.text(),List.copyOf(refs),answer.issue(),answer.exactEmployeeMiss());
  }
  private Verified verifyContent(Actor actor, Candidate candidate) {
    if (candidate.employeeSelection() != null) return candidate.employeeSelection().verify(actor, directory);
    if (!candidate.parts().isEmpty()) {
      var answers = candidate.parts().stream().map(part -> verifyPart(actor, part)).toList();
      String body = answers.stream().map(Verified::text)
          .map(text -> candidate.singleLine() ? text.replaceAll("\\s*\\R\\s*", " ") : text)
          .collect(java.util.stream.Collectors.joining(candidate.singleLine() ? " " : "\n\n"));
      var refs = answers.stream().flatMap(part -> part.references().stream()).distinct().toList();
      return new Verified(body, refs);
    }
    if (!candidate.sources().isEmpty()) {
      if (!resources.authorized(actor, candidate.sources()).containsAll(candidate.sources()))
        throw new ChangedEvidence("查询依据已经变化，请重新查询。");
      return new Verified(candidate.text(), candidate.sources());
    }
    if (candidate.directory() != null) {
      var query = candidate.directory();
      try {
        var resolution = directory.resolveQuestion(actor, query);
        var answer = resolution.summary();
        if (resolution.exactMiss() && !employeeHints.isEmpty()) {
          var refs = new java.util.LinkedHashSet<Ref>();
          refs.add(answer.label().reference());
          var options = new java.util.ArrayList<String>();
          for (var hint : employeeHints) {
            if (!query.subject().equals(hint.literal())) continue;
            directory.checkedEmployee(actor, hint).ifPresent(employee -> {
              if (refs.add(employee.label().reference())) options.add(hint.name() + "（员工编号 " + hint.id() + "）");
            });
          }
          if (!options.isEmpty()) return new Verified("工作通讯录未找到与「" + query.subject()
              + "」精确匹配的在职员工。本机词库给出的近音候选：" + String.join("、", options)
              + "。请用员工编号确认要查哪一位。", List.copyOf(refs), "NEEDS_INPUT");
        }
        return new Verified(answer.text(), List.of(answer.label().reference()), resolution.needsInput() ? "NEEDS_INPUT" : null, resolution.exactMiss());
      } catch (AccessDenied denied) {
        return new Verified(query.kind() == DirectoryQuestion.Kind.MANAGER
            ? "当前账号没有查看这项部门负责人信息的权限。" : "当前账号没有读取公司工作通讯录的权限。", List.of(),"DENIED");
      }
    }
    var expected = candidate.amount();
    if (expected == null) return new Verified(candidate.text(), List.of());
    var current = amounts.read(actor, expected.projectId(), candidate.explicitContract() ? expected.contractId() : null);
    if (!expected.equals(current)) throw new ChangedEvidence("合同依据已变化，请重新查询。");
    String response = "「%s」的合同登记金额为 %s %s。\n\n合同编号 %s，登记版本 %d。金额依据见本轮引用来源。"
        .formatted(current.projectName(), current.amount(), current.currency(), current.contractNumber(), current.revision());
    return new Verified(response, List.of(current.reference()));
  }
  boolean authorized(Actor actor, List<Ref> refs) {
    return refs.size()<=50 && refs.stream().allMatch(ResourceContexts::validId) && resources.authorized(actor,refs).containsAll(refs);
  }

  Verified verifyPart(Actor actor, Candidate part) {
    try { return verify(actor, part); }
    catch (ChangedEvidence | AccessDenied | AgentConversations.Missing unavailable) {
      for (var query : RankedLedgerQuestion.values()) {
        var prefix = "p/" + query.source.kind() + "/";
        if (part.sources().stream().anyMatch(ref -> BusinessEvidence.KIND.equals(ref.kind()) && ref.id().startsWith(prefix)))
          return new Verified(query.title + "：本轮作答期间依据或权限已变化，请重新查询这一项。", List.of(),"UNAVAILABLE");
      }
      return new Verified("有一项查询的依据或权限在作答期间已变化，请重新核对该项。", List.of(),"UNAVAILABLE");
    }
  }

  public Turn publish(Actor actor, String conversationId, String turnId, String prompt, Candidate candidate) {
    return publish(actor, conversationId, turnId, prompt, candidate, null);
  }
  Turn publish(Actor actor, String conversationId, String turnId, String prompt, Candidate candidate, String precedingTurnId) {
    if (candidate.awaitingCapability() != null)
      return conversations.appendWork(actor.employeeId(),conversationId,turnId,null,prompt,candidate.text(),null,
          List.of(),null,candidate.awaitingCapability(),List.of(),precedingTurnId);
    var answer = verify(actor, candidate);
    if (candidate.employeeSelection() != null)
      return conversations.appendWork(actor.employeeId(),conversationId,turnId,null,prompt,answer.text(),null,answer.references(),
          null,"NEEDS_INPUT".equals(answer.issue()) ? TurnIntent.Capability.PERSON.id() : null,List.of(),candidate.employeeSelection().precedingTurnId(),
          !"NEEDS_INPUT".equals(answer.issue()));
    if ("NEEDS_INPUT".equals(answer.issue()) && candidate.directory() != null && candidate.directory().kind() == DirectoryQuestion.Kind.PERSON)
      return conversations.appendWork(actor.employeeId(),conversationId,turnId,null,prompt,answer.text(),null,answer.references(),
          null,TurnIntent.Capability.PERSON.id(),List.of(),precedingTurnId);
    return conversations.appendWork(actor.employeeId(), conversationId, turnId, null, prompt, answer.text(), null, answer.references(), candidate.draft(), null, List.of(), precedingTurnId);
  }
}
