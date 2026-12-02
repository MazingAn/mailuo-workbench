package mailuo.workbench.ai.conversation.application;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import mailuo.workbench.ai.conversation.api.RecordField;
import mailuo.workbench.ai.conversation.api.ResourceContext.Ref;
import mailuo.workbench.ai.conversation.api.ResourceContext.Label;
import mailuo.workbench.ai.conversation.application.PrepareTurn.Candidate;
import mailuo.workbench.ai.conversation.application.TurnIntent.Capability;
import mailuo.workbench.ai.conversation.domain.AgentConversation.Turn;
import mailuo.workbench.platform.identity.api.AccessDenied;
import mailuo.workbench.platform.identity.api.Actor;

/** First handle unambiguous local operations. An interpreter may propose a capability, never a fact or URL. */
public final class TurnPlanner {
  public enum Mode { HARNESS, PUBLISH, HYBRID, GROUND, INFER }
  public enum Strategy { LOCAL, MODEL, HYBRID }
  record Route(Mode mode, Strategy strategy, Capability capability, Candidate candidate, List<Ref> references, List<Ref> evidence, ContractCustomer.Lookup lookup,
               List<Work> work, String registeredId, BusinessCapabilities.Status outcome,List<Ref> relationEvidence) {
    Route(Mode mode,Strategy strategy,Capability capability,Candidate candidate,List<Ref> references,List<Ref> evidence,
          ContractCustomer.Lookup lookup,List<Work> work,String registeredId,BusinessCapabilities.Status outcome) {
      this(mode,strategy,capability,candidate,references,evidence,lookup,work,registeredId,outcome,List.of());
    }
    Route withRelationEvidence(List<Ref> sources) {
      return new Route(mode,strategy,capability,candidate,references,evidence,lookup,work,registeredId,outcome,List.copyOf(sources));
    }
    Route(Mode mode, Strategy strategy, Capability capability, Candidate candidate, List<Ref> references, List<Ref> evidence, ContractCustomer.Lookup lookup) {
      this(mode,strategy,capability,candidate,references,evidence,lookup,List.of(),null,null);
    }
    String operation() { return registeredId != null ? registeredId : capability == null ? "conversation.general" : capability.id(); }
    Route outcome(BusinessCapabilities.Status status) {
      return new Route(mode,strategy,capability,candidate,references,evidence,lookup,work,registeredId,status,relationEvidence);
    }
    Route(Mode mode, Strategy strategy, Capability capability, Candidate candidate, List<Ref> references, List<Ref> evidence) {
      this(mode, strategy, capability, candidate, references, evidence, null);
    }
  }
  record Work(String clause, Route route) {}
  private final BusinessCapabilities capabilities;
  private record Topic(Capability capability, String subject, Ref resource) {}
  private static final Pattern QUOTED_TASK = Pattern.compile("^(?:请|请你|帮我|麻烦你|请帮我|把)?(?:翻译|复述|改写|润色|重复|用英文翻译|把以下.{0,15}翻译).{0,18}[：:“「《\\\"].*", Pattern.DOTALL);
  private static final Pattern GENERAL_TASK = Pattern.compile("^(?:(?:请|请你|帮我|请帮我|麻烦你))?(?:(?:你好|您好|谢谢|早上好)[呀啊！!。 ]*|(?:请)?用一句话解释为什么.{1,140}|(?:写|编)(?:一个|一篇|一首)(?:笑话|童话|小故事|诗)(?:[。！!]|$).*)$");
  private static final Pattern SHOW_SUMMARY = Pattern.compile("^(?:请|请帮我)?(?:查看|显示|展示|读取)(?:当前引用的?|这(?:个|份|家))?(?:项目|合同|客户)?(?:[《「“][^》」”]{1,100}[》」”])?的?(?:档案摘要|资料摘要|原始摘要|摘要)[。！!]?$");
  private final PrepareTurn local;
  private final TurnIntent.Interpreter interpreter;
  private final TurnIntent.Resources lookup;
  private final ResourceContexts resources;
  private final TurnMentions mentions;
  private final ContractRegisterQuestion.Answers register;
  private final ContractCustomer.Directory customers;
  private final FinalizeTurn verifier;
  private final List<Ref> verifiedHistory;
  private final boolean desktopExecution;
  private final TurnIntent.Exchange desktopInference;

  public TurnPlanner(PrepareTurn local, TurnIntent.Interpreter interpreter, TurnIntent.Resources lookup, ResourceContexts resources, FinalizeTurn verifier) {
    this(local, interpreter, lookup, resources, verifier, null);
  }

  public TurnPlanner(PrepareTurn local, TurnIntent.Interpreter interpreter, TurnIntent.Resources lookup, ResourceContexts resources,
                     FinalizeTurn verifier, ContractRegisterQuestion.Answers register) {
    this(local, interpreter, lookup, resources, verifier, register, null);
  }
  public TurnPlanner(PrepareTurn local, TurnIntent.Interpreter interpreter, TurnIntent.Resources lookup, ResourceContexts resources,
                     FinalizeTurn verifier, ContractRegisterQuestion.Answers register, ContractCustomer.Directory customers) {
    this(local,interpreter,lookup,resources,verifier,register,customers,BusinessCapabilities.defaults());
  }
  public TurnPlanner(PrepareTurn local, TurnIntent.Interpreter interpreter, TurnIntent.Resources lookup, ResourceContexts resources,
      FinalizeTurn verifier, ContractRegisterQuestion.Answers register, ContractCustomer.Directory customers, BusinessCapabilities capabilities) {
    this(local,interpreter,lookup,resources,verifier,register,customers,capabilities,null,null);
  }
  private TurnPlanner(PrepareTurn local, TurnIntent.Interpreter interpreter, TurnIntent.Resources lookup, ResourceContexts resources,
      FinalizeTurn verifier, ContractRegisterQuestion.Answers register, ContractCustomer.Directory customers, BusinessCapabilities capabilities,
      List<Ref> verifiedHistory, TurnIntent.Exchange desktopInference) {
    this.verifiedHistory = verifiedHistory;
    this.desktopInference = desktopInference;
    this.desktopExecution = desktopInference != null;
    this.capabilities = capabilities;
    this.customers = customers;
    this.register = register;
    this.local = local;
    this.interpreter = interpreter;
    this.lookup = lookup;
    this.resources = resources;
    this.mentions = new TurnMentions(resources);
    this.verifier = verifier;
  }
  static boolean quotedTask(String text) { return QUOTED_TASK.matcher(text.strip()).matches(); }
  TurnPlanner withDesktopInference(TurnIntent.Exchange exchange) {
    return new TurnPlanner(local,interpreter,lookup,resources,verifier,register,customers,capabilities,verifiedHistory,exchange);
  }
  public TurnPlanner withVerifiedHistory(List<Ref> references) {
    return new TurnPlanner(local,interpreter,lookup,resources,verifier,register,customers,capabilities,List.copyOf(references),desktopInference);
  }
  private static Route publish(Capability capability, Candidate candidate, boolean interpreted) {
    return new Route(Mode.PUBLISH, interpreted ? Strategy.HYBRID : Strategy.LOCAL, capability, candidate, List.of(), List.of());
  }
  static Route message(Capability capability, String text, boolean interpreted) {
    return publish(capability, new Candidate(text), interpreted);
  }
  private static Route ask(Capability capability, String question) {
    return publish(capability, Candidate.awaiting(question, capability), true);
  }

  private static Route harness(Capability capability) {
    return new Route(Mode.HARNESS, Strategy.MODEL, capability, null, List.of(), List.of());
  }
  private static Capability directoryType(DirectoryQuestion query) {
    return switch (query.kind()) { case COUNT, OWN_COMPANY_COUNT -> Capability.COUNT; case ROSTER, OWN_COMPANY_ROSTER -> Capability.ROSTER; case PERSON, PERSON_ID -> Capability.PERSON;
      case DEPT_COUNT -> Capability.DEPT_COUNT; case DEPT_ROSTER -> Capability.DEPT_ROSTER; case MANAGER -> Capability.MANAGER; };
  }

  Route plan(Actor actor, String prompt, List<Ref> refs, Turn last, boolean modern) {
    return plan(actor, prompt, refs, last, modern, null, List.of());
  }

  Route plan(Actor actor, String prompt, List<Ref> refs, Turn last, boolean modern, List<ContractCustomer.Mention> hints) {
    return plan(actor, prompt, refs, last, modern, hints, null);
  }

  Route plan(Actor actor, String prompt, List<Ref> refs, Turn last, boolean modern, List<ContractCustomer.Mention> hints,
             ContractProjectRequest.Anchor anchor) {
    if (hints == null || hints.size() > 24 || hints.stream().anyMatch(h -> h == null || !h.valid(prompt)))
      throw new IllegalArgumentException("客户匹配片段无效");
    if (!desktopExecution && modern && customers != null && register != null && refs.isEmpty() && !hints.isEmpty() && !prompt.contains("\n<对话附件")
        && !textTransformation(prompt) && !draftOnly(prompt) && !requestsStateTransition(prompt)) {
      var literals = hints.stream().map(ContractCustomer.Mention::literal).distinct().toList();
      if (literals.size() == 1) {
        var literal = literals.getFirst();
        var query = ContractRegisterQuestion.selectionForMention(prompt, literal);
        if (query != null) {
          List<Label> found;
          try { found = mentions.discover(actor, prompt, refs).named(); }
          catch (TurnIntent.Clarify tooMany) { return message(Capability.CLARIFY, tooMany.getMessage(), false); }
          if (found.stream().allMatch(label -> label.reference().kind().equals("CUSTOMER")
              && hints.stream().anyMatch(h -> h.id().equals(label.reference().id())))) {
            var lookup = new ContractCustomer.Lookup(literal, ContractRegisterQuestion.customerRole(prompt), query);
            return matchCustomer(actor, lookup, hints.stream().map(ContractCustomer.Mention::suggestion).distinct().toList(),
                true, false, false);
          }
        }
      }
    }
    return planPart(actor, prompt, refs, last, modern, null, List.of(), null, true, anchor);
  }

  public record ScopedPart(String reply, List<Ref> references, String employeeLiteral) {}
  public record Scoped(String mode, String capability, String reply, List<Ref> references, List<ScopedPart> parts,
                       boolean awaitingEmployee, String awaitingOperation) {
    public Scoped(String mode, String capability, String reply, List<Ref> references, List<ScopedPart> parts, boolean awaitingEmployee) {
      this(mode,capability,reply,references,parts,awaitingEmployee,null);
    }
    public Scoped(String mode, String capability, String reply, List<Ref> references) { this(mode,capability,reply,references,List.of(),false); }
  }
  private static ScopedPart scopedPart(String clause, Candidate candidate, FinalizeTurn.Verified answer) {
    var subject = answer.exactEmployeeMiss() && candidate.directory() != null ? candidate.directory().subject() : null;
    return new ScopedPart(answer.text(),answer.references(),subject != null && clause.contains(subject) ? subject : null);
  }
  private static Scoped scopedAnswer(String capability, List<ScopedPart> parts, boolean awaitingEmployee) {
    String text = parts.stream().map(ScopedPart::reply).collect(java.util.stream.Collectors.joining("\n\n"));
    var refs = parts.stream().flatMap(part -> part.references().stream()).distinct().toList();
    return new Scoped("ANSWER",capability,text,refs,parts.stream().anyMatch(p -> p.employeeLiteral() != null) ? List.copyOf(parts) : List.of(),awaitingEmployee);
  }

  public Scoped scopedEmployee(Actor actor, String literal, List<DirectoryQuestion.EmployeeHint> hints) {
    var query = DirectoryQuestion.person(literal);
    DirectoryQuestion.EmployeeHint.validate(List.of(literal), hints);
    var checked = verifier.withEmployeeHints(hints).verify(actor, new Candidate(query));
    return new Scoped("ANSWER",Capability.PERSON.id(),checked.text(),checked.references(),List.of(),"NEEDS_INPUT".equals(checked.issue()));
  }

  List<DirectoryQuestion.EmployeeOption> scopedEmployeeOptions(Actor actor, Turn last) {
    return verifier.employeeOptions(actor, last);
  }

  Scoped scopedSelection(Actor actor, Turn last, ScopedTurns.Selection decision) {
    var options = scopedEmployeeOptions(actor, last);
    if (options.isEmpty() || decision.action() == ScopedTurns.Action.SELECT && options.stream().noneMatch(option -> option.id().equals(decision.value())))
      throw new IllegalStateException("该员工选项已不可用，请刷新后重新选择。");
    var selection = new EmployeeSelection(last.id(), last.references(), decision.value(), decision.action() == ScopedTurns.Action.CANCEL);
    var checked = verifier.verify(actor, new Candidate(selection));
    return new Scoped("ANSWER",Capability.PERSON.id(),checked.text(),checked.references(),List.of(),"NEEDS_INPUT".equals(checked.issue()));
  }

  public Scoped planScoped(Actor actor, String prompt, List<Ref> refs, String scene, List<Ref> previousReferences) {
    return planScoped(actor, prompt, refs, scene, previousReferences, null);
  }

  Scoped planScoped(Actor actor, String prompt, List<Ref> refs, String scene, List<Ref> previousReferences, Turn last) {
    if (!List.of("CONTRACT_INTAKE", "CONTRACT_FOLLOW_UP").contains(scene) || prompt == null || prompt.isBlank()
        || prompt.length() > 16000 || refs == null || refs.size() > 8 || refs.stream().anyMatch(r -> !ResourceContexts.validId(r)))
      throw new IllegalArgumentException("专用对话预处理参数无效");
    var prior = previousReferences == null ? List.<Ref>of() : previousReferences;
    if (prior.size() > 50 || prior.stream().anyMatch(r -> !ResourceContexts.validId(r))) throw new IllegalArgumentException("上轮来源无效");
    var route = plan(actor, prompt.strip(), refs, last, true, scene, prior);
    var capability = route.operation();
    if (route.mode() == Mode.GROUND) return new Scoped("ANSWER", capability, "请提供客户的 CRM 登记姓名或编号，或在输入框引用该客户。", List.of());
    if (!route.work().isEmpty()) {
      var parts=new ArrayList<ScopedPart>();
      for (var work:route.work()) {
        var child=work.route();
        if (child.mode()==Mode.PUBLISH && child.candidate().draft()==null) {
          var result=verifier.verifyPart(actor,child.candidate());
          parts.add(scopedPart(work.clause(), child.candidate(), result));
        } else {
          String reason=child.mode()==Mode.GROUND ? "需要提供客户的 CRM 登记姓名或编号。" :
              child.mode()==Mode.HYBRID ? "这项分析需要引用资料，请在完整对话单独发起。" :
              "需要在对应的办理界面打开并确认。";
          parts.add(new ScopedPart("关于「"+work.clause()+"」"+reason,List.of(),null));
        }
      }
      return scopedAnswer(capability,parts,false);
    }
    if (route.mode() == Mode.PUBLISH) {
      var verified = verifier.verify(actor, route.candidate());
      var candidate = route.candidate();
      boolean awaitingEmployee = Capability.PERSON.id().equals(candidate.awaitingCapability())
          || route.capability() == Capability.PERSON && "NEEDS_INPUT".equals(verified.issue());
      var scoped = scopedAnswer(capability,List.of(scopedPart(prompt,candidate,verified)),awaitingEmployee);
      if (!awaitingEmployee && candidate.awaitingCapability() != null)
        return new Scoped(scoped.mode(),capability,scoped.reply(),scoped.references(),scoped.parts(),false,candidate.awaitingCapability());
      return scoped;
    }
    if (route.capability() == Capability.NOTE || route.capability() == Capability.INTERVIEW)
      return new Scoped("ANSWER", capability, "这项办理需要在普通对话或对应业务入口核对办理卡。当前没有写入记录。", List.of());
    if (route.mode() == Mode.HYBRID) {
      var sources = new ArrayList<>(route.references());
      sources.addAll(route.evidence());
      return new Scoped("CONTEXT", capability, null, List.copyOf(sources));
    }
    return new Scoped("DELEGATE", capability, null, List.of());
  }

  private Route plan(Actor actor, String prompt, List<Ref> refs, Turn last, boolean modern, String scene, List<Ref> prior) {
    return planPart(actor, prompt, refs, last, modern, scene, prior, null, true);
  }

  private Route planPart(Actor actor, String prompt, List<Ref> refs, Turn last, boolean modern, String scene,
                         List<Ref> prior, TurnIntent.Decision proposed, boolean allowBatch) {
    return planPart(actor, prompt, refs, last, modern, scene, prior, proposed, allowBatch, null);
  }
  private Route planPart(Actor actor, String prompt, List<Ref> refs, Turn last, boolean modern, String scene,
                         List<Ref> prior, TurnIntent.Decision proposed, boolean allowBatch, ContractProjectRequest.Anchor anchor) {
    int attachment = prompt.indexOf("\n<对话附件");
    String question = attachment < 0 ? prompt : prompt.substring(0, attachment).strip();
    if (desktopExecution && (allowBatch || proposed != null)) {
      if (!refs.isEmpty() && resources.authorized(actor,refs).size() != refs.stream().distinct().count())
        throw new TurnIntent.Unavailable(TurnIntent.Failure.INVALID_CONTEXT);
      // Every desktop utterance enters the model planner before any local business handler.
      // Attachment bodies are evidence for the eventual handler, never planner instructions.
      String intentText = question.isBlank() && attachment >= 0 ? "本轮仅提供了对话附件。" : question;
      return semanticPlan(actor,intentText,refs,last,scene,prior,proposed,allowBatch,anchor,attachment,null,
          previousTopic(actor,last,prior,intentText),true);
    }
    if (quotedTask(question) || question.isBlank() || (attachment < 0 && GENERAL_TASK.matcher(question).matches()
        && refs.isEmpty() && !question.matches(".*(?:公司|部门|合同|项目|客户|员工|当前|这份|这个|那个).*")))
      return harness(Capability.GENERAL);
    boolean jointlyInterpreted = modern && allowBatch && attachment < 0 && TurnClauses.spansBusinessRecords(question)
        && !textTransformation(question) && !draftOnly(question) && !requestsStateTransition(question);
    if (modern && proposed == null && refs.isEmpty() && attachment < 0) {
      var direct = capabilities.direct(question);
      if (direct.isPresent()) return registered(actor,question,"",refs,direct.get(),false);
    }
    if (jointlyInterpreted || proposed != null)
      return semanticPlan(actor, question, refs, last, scene, prior, proposed, allowBatch, anchor, attachment, null,
          previousTopic(actor,last,prior,question), true);
    if (anchor != null && attachment < 0 && ContractProjectRequest.readsProgress(question)) return linkedProgress(actor, anchor);
    if (modern && attachment < 0 && ContractProjectRequest.readsProgress(question)) {
      var previousRefs = last == null ? prior : last.references();
      boolean priorContractRecord = refs.isEmpty() && previousRefs.stream().noneMatch(ref -> "PROJECT".equals(ref.kind()) || "CUSTOMER".equals(ref.kind()))
          && previousRefs.stream().anyMatch(root -> "CONTRACT".equals(root.kind())
              && previousRefs.stream().anyMatch(proof -> BusinessEvidence.proves(proof, root)));
      if ((refs.size() == 1 && "CONTRACT".equals(refs.getFirst().kind())) || priorContractRecord)
        return projectsOnContract(actor, refs, List.of(), last, previousRefs, null, false);
    }
    if (modern && scene == null && attachment < 0 && ContractProjectRequest.direct(question))
      return prepareProjectLink(actor, refs, last, List.of(), false);
    if (modern && register != null && attachment < 0) {
      var query = ContractRegisterQuestion.local(question);
      if (query != null && (refs.isEmpty() || question.matches("(?s).*(?:公司|本司|全司).*")))
        return latestContract(actor, query, null, false);
      var previousRefs = last == null ? prior : last.references();
      if (refs.isEmpty() && previousRefs.size() == 1 && ContractRegisterQuestion.SOURCE.equals(previousRefs.getFirst().kind())) {
        if (ContractRegisterQuestion.projectFollowup(question) && !textTransformation(question) && !draftOnly(question)) {
          try {
            if (mentions.discover(actor, question, refs).named().isEmpty())
              return latestContract(actor, new ContractRegisterQuestion(false, false).withProjects(), previousRefs.getFirst(), false);
          } catch (TurnIntent.Clarify tooMany) { return message(Capability.CLARIFY, tooMany.getMessage(), false); }
        }
        var fields = ContractRegisterQuestion.continuation(question);
        if (fields != null) return latestContract(actor, fields, previousRefs.getFirst(), false);
      }
    }
    if (allowBatch && modern && attachment < 0) {
      var clauses = TurnClauses.independent(question);
      if (!clauses.isEmpty()) {
        if (clauses.stream().allMatch(clause -> uniquelyBoundField(actor,clause,refs))) {
          if (clauses.size() > TurnIntent.MAX_STEPS) return message(Capability.CLARIFY, "请分批发送这些事项。", false);
          var work = new ArrayList<Work>();
          for (var clause : clauses) work.add(new Work(clause,planPart(actor,clause,refs,last,true,scene,prior,null,false)));
          return batch(question, work);
        }
        return semanticPlan(actor,question,refs,last,scene,prior,null,true,anchor,attachment,null,
            previousTopic(actor,last,prior,question),true);
      }
    }
    var segments=allowBatch && modern && attachment<0 ? TurnClauses.separateRequests(question) : List.<String>of();
    if (!segments.isEmpty() && (!draftOnly(question) || segments.stream().anyMatch(s->!draftOnly(s) && uniquelyBoundField(actor,s,refs))))
      return semanticPlan(actor,question,refs,last,scene,prior,null,true,anchor,attachment,null,previousTopic(actor,last,prior,question),true);
    TurnMentions.Discovery discovery = null;
    if (scene != null && DirectoryQuestion.parse(question) == null && explicitlyCurrentContract(question)) {
      try { discovery = mentions.discover(actor,question,refs); }
      catch (TurnIntent.Clarify ambiguous) { return message(Capability.CLARIFY,ambiguous.getMessage(),false); }
      if (discovery.named().isEmpty() || discovery.named().size() == 1 && "CONTRACT".equals(discovery.named().getFirst().reference().kind())
          && refs.contains(discovery.named().getFirst().reference())) return harness(Capability.SCENE);
    }
    if (local.recognizes(question)) {
      var query = DirectoryQuestion.parse(question);
      if (query == null && modern) {
        try { if (discovery == null) discovery = mentions.discover(actor,question,refs); }
        catch (TurnIntent.Clarify ambiguous) { return message(Capability.CLARIFY,ambiguous.getMessage(),false); }
        var names = discovery.named();
        if (names.size() == 1 && "CONTRACT".equals(names.getFirst().reference().kind()))
          return resource(actor,Capability.CONTRACT,"",List.of(names.getFirst().reference()),null,false,question);
      }
      if (query != null && query.kind() == DirectoryQuestion.Kind.MANAGER
          && !DirectoryRequestScope.currentManager(question, query.department()))
        return managerScopeUnavailable(false);
      if (query != null && query.kind() != DirectoryQuestion.Kind.MANAGER)
        return statistics(question, directoryType(query), query.department(), null, false);
      return publish(query == null ? Capability.AMOUNT : directoryType(query), local.prepare(actor, question, refs), false);
    }
    Topic previous = previousTopic(actor,last,prior,question);
    String slot = question.replaceFirst("^(?:(?:我(?:说的|指的|的意思)|刚才说的|指的|具体)(?:是)|就是|是)[：:，, ]*", "");
    if (attachment < 0 && refs.isEmpty() && EmployeeSelection.active(last)) {
      var selection = EmployeeSelection.reply(last, question);
      if (selection != null) return publish(Capability.PERSON, new Candidate(selection), false);
    }
    if (last!=null && last.references().isEmpty() && refs.isEmpty() && attachment<0
        && verifier!=null && Capability.PERSON.id().equals(last.awaitingCapability())
        && slot.matches("[\\p{L}0-9·_-]{1,64}[。.!！]?")) {
      String term=slot.replaceFirst("[。.!！]$","");
      if (verifier.hasExactEmployee(actor,term))
        return publish(Capability.PERSON,new Candidate(DirectoryQuestion.person(term)),false);
    }
    if (last != null && Capability.MANAGER.id().equals(last.awaitingCapability())
        && slot.matches("[\\p{L}0-9·_-]{1,64}(?:部|处|科|中心|办公室|组)[。.!！]?")) {
      String department = slot.replaceFirst("[。.!！]$", "");
      return publish(Capability.MANAGER, new Candidate(new DirectoryQuestion(DirectoryQuestion.Kind.MANAGER, department)), false);
    }
    if (DirectoryQuestion.requestsPreviousNames(question) && previous == null
        && (last == null ? prior : last.references()).stream().filter(r -> DirectoryQuestion.SOURCE.equals(r.kind())).distinct().count() > 1)
      return message(Capability.CLARIFY, "上轮核对了多项资料。你要看全公司名单，还是哪个部门的名单？", false);
    if (DirectoryQuestion.requestsPreviousNames(question) && previous != null && isStatistics(previous.capability)) {
      boolean scoped = previous.capability == Capability.DEPT_COUNT || previous.capability == Capability.DEPT_ROSTER;
      var query = new DirectoryQuestion(scoped ? DirectoryQuestion.Kind.DEPT_ROSTER : DirectoryQuestion.Kind.ROSTER, scoped ? previous.subject : null);
      return publish(directoryType(query), new Candidate(query), false);
    }
    if (last != null && (Capability.DEPT_COUNT.id().equals(last.awaitingCapability()) || Capability.DEPT_ROSTER.id().equals(last.awaitingCapability()))
        && slot.matches("[\\p{L}0-9·_-]{1,64}(?:部|处|科|中心|办公室|组)[。.!！]?")) {
      String department = slot.replaceFirst("[。.!！]$", "");
      return statistics(question, previous.capability, department, null, false);
    }
    if (!modern) return harness(null);

    return semanticPlan(actor,question,refs,last,scene,prior,proposed,allowBatch,anchor,attachment,discovery,previous,false);
  }

  private boolean uniquelyBoundField(Actor actor, String clause, List<Ref> refs) {
    if (DirectoryQuestion.parse(clause) != null || refs.isEmpty() && capabilities.direct(clause).isPresent()) return true;
    try {
      var records = mentions.discover(actor,clause,refs).named();
      return records.size() == 1 && RecordFieldQuestion.select(clause,records.getFirst()).isPresent();
    } catch (TurnIntent.Clarify ambiguous) {
      return false;
    }
  }

  private Topic previousTopic(Actor actor, Turn last, List<Ref> prior, String question) {
    if (last != null && last.awaitingCapability() != null)
      return Capability.find(last.awaitingCapability()).map(c -> new Topic(c,"",null)).orElse(null);
    var sources = last == null ? prior : last.references();
    if (desktopExecution && sources.isEmpty() && verifiedHistory != null) sources = verifiedHistory;
    return previous(actor,sources,question);
  }

  private Route semanticPlan(Actor actor, String question, List<Ref> refs, Turn last, String scene,
      List<Ref> prior, TurnIntent.Decision proposed, boolean allowBatch, ContractProjectRequest.Anchor anchor,
      int attachment, TurnMentions.Discovery discovery, Topic previous, boolean requireProposal) {
    // The planner needs the previous topic and selected resource types. No prior answers, roster, amount, or attachment body.
    try {
      if (discovery == null) discovery = desktopExecution ? mentions.hints(actor, question, refs, null) : mentions.discover(actor, question, refs);
    } catch (TurnIntent.Clarify ambiguous) {
      if (desktopExecution) throw new TurnIntent.Unavailable(TurnIntent.Failure.INVALID_CONTEXT);
      return message(Capability.CLARIFY, ambiguous.getMessage(), false);
    }
    var grounded = discovery.targets();
    var named = discovery.named();
    if (!requireProposal && customers != null && grounded.size() == 1 && grounded.getFirst().reference().kind().equals("CUSTOMER")) {
      var customer = grounded.getFirst();
      var literal = literalIn(question, customer.title());
      if (literal.isEmpty()) literal = literalIn(question, customer.detail());
      if (ContractRegisterQuestion.simpleCustomerSelection(question, literal)) {
        var query = ContractRegisterQuestion.forCustomer(question, literal, null);
        if (query != null) return latestContract(actor, query.bound(new ContractCustomer(customer.reference().id(),
            ContractRegisterQuestion.customerRole(question), "")), null, false);
      }
    }
    if (!requireProposal && draftOnly(question)) {
      if (grounded.size() > 1) return message(Capability.CLARIFY, "要依据哪份资料来拟这段文字？", false);
      if (grounded.size() == 1) {
        var ref = grounded.getFirst().reference();
        return resource(actor, Capability.valueOf(ref.kind()), "", List.of(ref), null, false,null);
      }
      if (previous != null && previous.resource != null && TurnObjectBinding.refersToCurrent(question))
        return resource(actor, Capability.valueOf(previous.resource.kind()), "", List.of(previous.resource), null, false,null);
      if (!question.matches("(?s).*(?:根据|依据|参照|照着).{0,80}(?:合同|项目|客户|档案).*"))
        return harness(Capability.GENERAL);
    }
    if (!requireProposal && SHOW_SUMMARY.matcher(question).matches() && grounded.size() == 1) {
      var ref = grounded.getFirst().reference();
      return resource(actor, Capability.valueOf(ref.kind()), "", List.of(ref), null, true,null);
    }
    if (!requireProposal && grounded.size() == 1) {
      var exactField = fieldAnswer(actor,question,grounded.getFirst(),false);
      if (exactField.isPresent()) return exactField.get();
    }
    var kinds = named.isEmpty() ? new ArrayList<>(refs.stream().map(Ref::kind).distinct().toList()) : new ArrayList<String>();
    for (var label : grounded) if (!kinds.contains(label.reference().kind())) kinds.add(label.reference().kind());
    if (scene != null) kinds.add(scene);
    var matched = named.stream().map(label -> {
      // Names are added to the model request only when the user already supplied the literal.
      String literal = literalIn(question, label.title());
      if (literal.isEmpty() && !"PROJECT".equals(label.reference().kind())) literal = literalIn(question, label.detail());
      return new TurnIntent.Mention(label.reference().kind(), literal);
    }).filter(m -> !m.literal().isEmpty()).distinct().toList();
    var priorCapability = anchor != null ? Capability.LINKED_PROJECTS.id() : previous == null ? "" : previous.capability.id();
    if (last != null && last.awaitingCapability() != null && capabilities.find(last.awaitingCapability()).isPresent())
      priorCapability = last.awaitingCapability();
    if (last != null && !last.parts().isEmpty()) {
      var priorSources=resources.authorized(actor,last.references());
      for (var source:priorSources) if (!kinds.contains(source.kind())) kinds.add(source.kind());
    }
    var pastTargets = verifiedHistory != null ? verifiedHistory : last == null ? List.<Ref>of() : ContextTargets.history(List.of(last));
    var objects = verifier == null ? null : verifier.targets();
    String previousDepartment = previous != null && switch (previous.capability()) {
      case MANAGER, DEPT_COUNT, DEPT_ROSTER -> true;
      default -> false;
    } ? previous.subject() : "";
    var context = new TurnIntent.Context(priorCapability, previousDepartment, kinds, matched,
        objects == null ? List.of() : objects.available(actor,refs,true),
        objects == null ? List.of() : objects.available(actor,pastTargets,false),
        last != null && last.awaitingCapability() != null && last.awaitingCapability().equals(priorCapability));
    TurnIntent.Decision decision;
    try {
      if (proposed != null) decision = proposed;
      else if (desktopExecution) {
        decision = interpreter.interpret(actor, question, context, desktopInference);
        desktopInference.requireReviewed();
      }
      else decision = interpreter.interpret(actor, question, context);
    } catch (TurnIntent.Unavailable failure) {
      if (desktopExecution && failure instanceof TurnIntent.InvalidProposal) desktopInference.requireReviewed();
      if (failure instanceof TurnIntent.InvalidProposal invalid && invalid.missing()!=null && refs.isEmpty()
          && pastTargets.isEmpty() && !discovery.overflow() && named.isEmpty() && objects!=null) {
        var missing=invalid.missing();
        if (missing.literals().stream().allMatch(literal->objects.match(actor,missing.kind(),literal).exactMiss()))
          return message(Capability.CLARIFY,"这组查询尚未执行，请明确要查询的"+objectField(missing.kind())+"。",true);
      }
      if (!desktopExecution && allowBatch && attachment<0) {
        var partial=localRemainder(actor,question,refs,last,scene,prior,failure);
        if (partial!=null) return partial;
      }
      if (failure instanceof TurnIntent.InvalidProposal)
        return message(Capability.CLARIFY,failure.publicMessage()+"本轮未执行业务操作，可用原话重试。",true);
      throw failure;
    }
    // Quoted text belongs to the requested text transformation, including any commands it contains.
    if (desktopExecution && quotedTask(question) && decision.type() != Capability.GENERAL)
      return harness(Capability.GENERAL);
    if (decision.type() == Capability.BATCH) {
      if (!allowBatch || !TurnClauses.covers(question, decision.steps()) || quotedTask(question))
        return message(Capability.CLARIFY, "请分开说明要查询的资料和要办理的事项。", true);
      if (objects!=null && refs.isEmpty() && pastTargets.isEmpty() && !discovery.overflow() && named.isEmpty()) {
        var missing = missingBatchInput(actor,decision.steps(),objects);
        if (missing!=null) return missing;
      }
      var work = new ArrayList<Work>();
      for (var step : decision.steps()) {
        Route part;
        try {
          part = planStep(actor,step,decision.steps(),work,refs,last,scene,prior,anchor,matched);
        } catch (AccessDenied denied) {
          part = message(step.decision().type(),"当前账号没有读取或办理这一项的权限。",true).outcome(BusinessCapabilities.Status.DENIED);
        } catch (TurnIntent.Unavailable unavailable) {
          part = message(step.decision().type(),unavailable.publicMessage(),true).outcome(BusinessCapabilities.Status.UNAVAILABLE);
        } catch (AgentConversations.Missing unavailable) {
          part = message(step.decision().type(),"这项资料当前无法核对。",true).outcome(BusinessCapabilities.Status.UNAVAILABLE);
        } catch (RuntimeException failure) {
          org.slf4j.LoggerFactory.getLogger(TurnPlanner.class).warn("Capability preparation failed: {} ({})",step.capability(),failure.getClass().getSimpleName());
          part=message(step.decision().type(),"本项业务服务未能返回结果，可稍后重试。",true).outcome(BusinessCapabilities.Status.UNAVAILABLE);
        }
        work.add(new Work(step.clause(),part));
      }
      return batch(question, work);
    }
    boolean inheritedLiteral=proposed!=null && decision.binding()!=null && decision.binding().use()==TurnIntent.BindingUse.SUBJECT_LITERAL;
    if (decision.target() != null) return targeted(actor, question, decision, refs, pastTargets);
    if (decision.diagnostic()!=null)
      return diagnostic(decision,question);
    if (decision.type() == Capability.REGISTERED) {
      var handler = capabilities.find(decision.capability());
      if (handler.isEmpty()) return message(Capability.UNSUPPORTED,"该能力目前不可用。",true);
      var reviewHistory = desktopExecution && proposed == null && allowBatch && refs.isEmpty() && attachment < 0
          && named.isEmpty() && desktopInference.hasRemainingAttempt() ? pastTargets : List.<Ref>of();
      return registered(actor,question,decision.subject(),refs,handler.get(),true,inheritedLiteral,null,reviewHistory);
    }
    String subject = decision.subject();
    var capability = decision.type();
    // Explicitly changing the state of a record cannot be executed by appending a note.
    if (capability != Capability.SCENE && requestsStateTransition(question) && !question.matches("(?s).*(?:如何|怎么|能否|可不可以|能不能|示例|举例).*")) capability = Capability.ACTION;
    String recordKind = desktopExecution ? switch (capability) {
      case PROJECT, AMOUNT -> "PROJECT";
      case CONTRACT -> "CONTRACT";
      case CUSTOMER -> "CUSTOMER";
      default -> null;
    } : null;
    if (desktopExecution && discovery.overflow()) {
      // A truncated cross-domain hint page cannot establish uniqueness or authorize an unfiltered ledger read.
      String domain = switch (capability) {
        case COUNT, ROSTER, DEPT_COUNT, DEPT_ROSTER -> "CUSTOMER";
        default -> recordKind;
      };
      if (domain != null) {
        try { discovery = mentions.hints(actor, question, refs, domain).complete(); }
        catch (TurnIntent.Clarify ambiguous) { return message(Capability.CLARIFY, ambiguous.getMessage(), true); }
        named = discovery.named();
        grounded = discovery.targets();
      } else if (switch (capability) {
        case LATEST_CONTRACT, LATEST_ACTIVITY, HIGHEST_CONTRACT, LINKED_PROJECTS, LINK_PROJECT -> true;
        default -> false;
      }) return ask(capability,"请引用本次要核对的具体档案，或限定查询范围。");
    }
    if (recordKind != null) {
      named = named.stream().filter(label -> recordKind.equals(label.reference().kind())).toList();
      grounded = named.isEmpty() ? discovery.selected().stream().filter(label -> recordKind.equals(label.reference().kind())).toList() : named;
    }
    if (anchor != null && capability == Capability.LINKED_PROJECTS && named.isEmpty() && attachment < 0
        && !TurnObjectBinding.namesNewTarget(question) && !textTransformation(question) && !draftOnly(question))
      return linkedProgress(actor, anchor);
    boolean namesGroundedObject = named.size() == 1;
    var priorRefs = last == null ? prior : last.references();
    var ledgerRefs=priorRefs.stream().filter(ref->ContractRegisterQuestion.SOURCE.equals(ref.kind())).distinct().toList();
    Ref priorContract=ledgerRefs.size()==1 && (priorRefs.size()==1 || last!=null && !last.parts().isEmpty()) ? ledgerRefs.getFirst() : null;
    if (capability == Capability.PROJECT && priorContract != null && refs.isEmpty() && named.isEmpty() && subject.isEmpty()
        && !textTransformation(question) && !requestsStateTransition(question)) capability = Capability.LINKED_PROJECTS;
    boolean reading = !textTransformation(question) && !requestsStateTransition(question) && switch (capability) {
      case PROJECT,CONTRACT,CUSTOMER,AMOUNT -> true;
      case GENERAL,CLARIFY,SCENE -> !desktopExecution;
      default -> false;
    };
    if (reading && inheritedLiteral) {
      String inheritedSubject=subject;
      String destination=capability.name();
      if (named.stream().anyMatch(label->!label.reference().kind().equals(destination)
          || !inheritedSubject.equalsIgnoreCase(label.title()) && !inheritedSubject.equalsIgnoreCase(label.detail())))
        return ask(capability,"本项同时指定了新的档案和前一项的名字，请确认查询对象。");
    }
    if (reading && named.size() > 1)
      return message(Capability.CLARIFY, "这句话匹配到多份档案，请引用要查询的那一份。", true);
    if (reading && namesGroundedObject && (recordKind == null || subject.isEmpty() || subject.equalsIgnoreCase(named.getFirst().title())
        || !"PROJECT".equals(recordKind) && subject.equalsIgnoreCase(named.getFirst().detail()))) {
      var target = named.getFirst().reference();
      if (capability != Capability.AMOUNT || !target.kind().equals("PROJECT")) capability = Capability.valueOf(target.kind());
      refs = List.of(target);
      subject = "";
    }
    // A model slot is not an identifier. Without a newly named target, an explicit follow-up binds the
    // previously verified record independently of how the model tokenized a field such as “计划上”.
    if (reading && !inheritedLiteral && named.isEmpty() && !subject.isEmpty() && TurnObjectBinding.refersToCurrent(question)) {
      var selected = discovery.selected();
      Ref current = selected.size() == 1 ? selected.getFirst().reference()
          : refs.isEmpty() && previous != null ? previous.resource() : null;
      if (current != null && (recordKind == null || recordKind.equals(current.kind()))) {
        if (capability != Capability.AMOUNT || !"PROJECT".equals(current.kind())) capability = Capability.valueOf(current.kind());
        subject = "";
        refs = List.of(current);
      }
    }
    if (reading && named.isEmpty() && subject.isEmpty() && (previous != null && previous.resource() != null || !discovery.selected().isEmpty())
        && TurnObjectBinding.namesNewTarget(question))
      return message(Capability.CLARIFY,"请补充本轮要查的档案全名或编号，或在输入框引用它。",true);
    boolean implicitFollowUp = previous != null && previous.resource != null && refs.isEmpty() && TurnObjectBinding.refersToCurrent(question);
    if (!desktopExecution && (capability == Capability.CLARIFY || capability == Capability.GENERAL) && implicitFollowUp
        && !namesGroundedObject && !textTransformation(question) && !requestsStateTransition(question)) {
      capability = Capability.valueOf(previous.resource.kind());
      subject = "";
    } else if (!inheritedLiteral && grounded.size() == 1 && refs.isEmpty()) {
      refs = List.of(grounded.getFirst().reference());
    }
    // A validated department from a signed source is a contextual argument. Leave the
    // literal slot empty so directory scope checks can still detect a new name or filter.
    boolean useVerifiedDepartment = desktopExecution && !previousDepartment.isEmpty() && previousDepartment.equals(subject)
        && !question.contains(subject) && refs.isEmpty() && grounded.isEmpty()
        && (capability == Capability.MANAGER || capability == Capability.DEPT_COUNT || capability == Capability.DEPT_ROSTER);
    if (useVerifiedDepartment) subject = "";
    // An ambiguous proposal must not silently acquire a department (or another default object).
    if (!inheritedLiteral && !subject.isEmpty() && !question.toLowerCase(java.util.Locale.ROOT).contains(subject.toLowerCase(java.util.Locale.ROOT)))
      return message(capability, "请告诉我要查的对象名称，或在本轮引用对应资料。", true);
    try {
      return switch (capability) {
        case COUNT, ROSTER, DEPT_COUNT, DEPT_ROSTER -> {
          boolean customerMention=named.stream().anyMatch(label->"CUSTOMER".equals(label.reference().kind()));
          boolean selectedCustomer=discovery.selected().stream().anyMatch(label->"CUSTOMER".equals(label.reference().kind()));
          if (customerMention || selectedCustomer && decision.recordProjection()!=TurnIntent.RecordProjection.CURRENT_EMPLOYER
              && DirectoryQuestion.parse(question)==null)
            yield message(Capability.UNSUPPORTED,"工作通讯录只覆盖本公司在职员工，无法据此核实所指客户的人员统计。",true);
          boolean ownDirectory=(capability==Capability.COUNT || capability==Capability.ROSTER) && subject.isEmpty() && named.isEmpty();
          if (useVerifiedDepartment) {
            var scope = DirectoryRequestScope.forStatistics(question,"");
            if (scope.area() == DirectoryRequestScope.Area.UNSUPPORTED)
              yield message(Capability.UNSUPPORTED,"工作通讯录只提供当前在职人员及主归属部门，无法核实你指定范围的人数或名单。",true);
            if (!scope.department().isBlank() && !scope.department().equals(previousDepartment)
                && verifier.matchesDepartment(actor,scope.department()))
              yield ask(capability,"本轮提到的部门和上轮不同，请确认要查哪个部门。");
            var kind = capability == Capability.DEPT_COUNT ? DirectoryQuestion.Kind.DEPT_COUNT : DirectoryQuestion.Kind.DEPT_ROSTER;
            yield publish(capability,new Candidate(new DirectoryQuestion(kind,previousDepartment)),true);
          }
          yield statistics(question, capability, subject, previous, true, ownDirectory);
        }
        case MANAGER -> {
          if (!DirectoryRequestScope.currentManager(question, subject)) yield managerScopeUnavailable(true);
          String department = subject.isEmpty() ? previousDepartment : subject;
          yield department.isEmpty() ? ask(capability, "你想查哪个部门的负责人？")
              : publish(capability, new Candidate(new DirectoryQuestion(DirectoryQuestion.Kind.MANAGER, department)), true);
        }
        case LATEST_ACTIVITY, HIGHEST_CONTRACT -> {
          var selection = capability == Capability.LATEST_ACTIVITY ? RankedLedgerQuestion.PROJECT : RankedLedgerQuestion.CONTRACT;
          if (!subject.isEmpty() || !refs.isEmpty() || !named.isEmpty() || !selection.fitsScope(question)
              || textTransformation(question) || draftOnly(question) || requestsStateTransition(question))
            yield message(capability, selection.title + "：当前查询无法核实你指定的范围。", true);
          String period = selection == RankedLedgerQuestion.CONTRACT ? ContractRegisterQuestion.rankingPeriod(question) : "";
          var source = period.isEmpty() ? selection.source : new Ref(selection.source.kind(), selection.source.id()+"/"+period);
          yield ledgerSelection(actor, selection, source);
        }
        case LATEST_CONTRACT -> {
          if (decision.contractSelection()!=null)
            yield selectedContract(actor,question,decision,named,discovery.selected(),priorContract,inheritedLiteral);
          if (register != null && customers != null) {
            var candidates = grounded.stream().filter(label -> label.reference().kind().equals("CUSTOMER")).toList();
            if (candidates.size() > 1 || !candidates.isEmpty() && grounded.size() > 1)
              yield message(Capability.CLARIFY, "匹配到多个客户或档案，请提供客户编号以限定合同。", true);
            String literal = subject;
            if (literal.isEmpty() && candidates.size() == 1) {
              literal = literalIn(question, candidates.getFirst().title());
              if (literal.isEmpty()) literal = literalIn(question, candidates.getFirst().detail());
            }
            if (!literal.isEmpty() || candidates.size() == 1) {
              var role = ContractRegisterQuestion.customerRole(question);
              var query = literal.isEmpty() ? ContractRegisterQuestion.local(question) : ContractRegisterQuestion.forCustomer(question, literal, decision.columns());
              if (query == null || textTransformation(question))
                yield message(Capability.CLARIFY, "请说明要按哪个客户和签订期间查合同。", true);
              if (candidates.size() == 1 && (literal.isEmpty() || candidates.getFirst().title().equalsIgnoreCase(literal)
                  || candidates.getFirst().detail().equalsIgnoreCase(literal)))
                yield latestContract(actor, query.bound(new ContractCustomer(candidates.getFirst().reference().id(), role, "")), null, true);
              yield customerContract(actor, new ContractCustomer.Lookup(literal, role, query));
            }
          }
          var selection = ContractRegisterQuestion.interpreted(question, decision.columns());
          if (selection != null && decision.columns() != null && !question.matches("(?s).*(?:公司|本司|全司|单位).*")
              && ContractRegisterQuestion.interpreted(question, null) == null) selection = null;
          if (selection == null || register == null || !named.isEmpty() || !refs.isEmpty() && !question.matches("(?s).*(?:公司|本司|全司).*"))
            yield message(Capability.CLARIFY, "可以按签订日期查最近一份，也可以指定签订年份或月份。你要用哪个范围？", true);
          yield latestContract(actor, selection, null, true);
        }
        case AMOUNT -> publish(capability, local.amount(actor, subject, effectiveRefs(refs, previous, "PROJECT")), true);
        case LINKED_PROJECTS -> {
          if (attachment >= 0 || textTransformation(question) || draftOnly(question) || requestsStateTransition(question)
              || !subject.isEmpty() && !ContractProjectRequest.pointerLiteral(subject)
              && grounded.stream().noneMatch(label -> decision.subject().equals(label.title()) || decision.subject().equals(label.detail())))
            yield message(Capability.CLARIFY, "先确定要查哪份合同，再核对它的项目关联和进度。", true);
          yield projectsOnContract(actor, refs, named, last, priorRefs, priorContract, true);
        }
        case LINK_PROJECT -> {
          if (scene != null || attachment >= 0 || textTransformation(question) || draftOnly(question)
              || ContractProjectRequest.nonAction(question) || (named.isEmpty() && refs.isEmpty() && TurnObjectBinding.namesNewTarget(question)))
            yield message(Capability.CLARIFY, "要查看对应项目，还是要为合同办理项目关联？", true);
          // Carry one verified source into a review card; the owning domain still resolves and confirms the contract.
          yield prepareProjectLink(actor, refs, last, named, true);
        }
        case PROJECT, CONTRACT, CUSTOMER -> resource(actor, capability, subject, refs, implicitFollowUp ? previous : null, false,
            grounded.size()==1 ? null : question,decision.recordProjection());
        case PERSON -> subject.isBlank() ? ask(capability, "你要核对哪位员工？请给出工作姓名或编号。")
            : publish(capability,new Candidate(DirectoryQuestion.person(subject)),true);
        case GENERAL, NOTE, INTERVIEW -> harness(capability);
        case SCENE -> scene != null ? harness(capability) : message(capability, "请引用要查询的合同，或从合同详情打开办理对话。", true);
        case REGISTERED, BATCH -> throw new IllegalStateException("复合查询必须逐项解析");
        case CLARIFY -> message(capability, "你希望先查哪项资料，还是要办理一项变更？请指出对象和要得到的结果。", true);
        case ACTION -> message(capability, "这项变更还没有接入可确认的对话办理接口。当前没有修改业务记录。", true);
        case UNSUPPORTED -> message(capability, "现有接口不足以核实这项业务事实。可以按具体项目、合同、客户或部门查询。", true);
      };
    } catch (TurnIntent.Clarify reason) {
      return capability.acceptsSubject() ? ask(capability, reason.getMessage()) : message(capability, reason.getMessage(), true);
    } catch (AccessDenied denied) {
      return message(capability, "当前账号没有查看这项业务资料的权限。", true).outcome(BusinessCapabilities.Status.DENIED);
    }
  }

  private Route localRemainder(Actor actor,String question,List<Ref> refs,Turn last,String scene,List<Ref> prior,TurnIntent.Unavailable error) {
    var clauses=TurnClauses.separateRequests(question);
    if (clauses.isEmpty()) return null;
    // Before attempting even one read, establish that no other fragment qualifies its scope.
    boolean independent=clauses.stream().allMatch(clause-> capabilities.direct(clause).isPresent()
        || local.recognizes(clause) || register!=null && ContractRegisterQuestion.local(clause)!=null
        || uniquelyBoundField(actor,clause,refs) || TurnClauses.selfContainedRequest(clause));
    if (!independent) return null;
    var parts=new ArrayList<Work>();
    boolean answered=false;
    for (var clause:clauses) {
      Route route=null;
      var menu=refs.isEmpty()?capabilities.direct(clause):Optional.<BusinessCapabilities.Registration>empty();
      if (menu.isPresent()) route=registered(actor,clause,"",List.of(),menu.get(),false);
      else {
        try {
          if (register!=null && refs.isEmpty() && ContractRegisterQuestion.local(clause)!=null)
            route=latestContract(actor,ContractRegisterQuestion.local(clause),null,false);
          else if (local.recognizes(clause)) route=planPart(actor,clause,refs,last,false,scene,prior,null,false);
          else {
            var named=mentions.discover(actor,clause,refs).named();
            if (named.size()==1) route=fieldAnswer(actor,clause,named.getFirst(),false).orElse(null);
          }
        } catch (TurnIntent.Clarify ignored) { /* Ambiguous inputs remain unresolved. */ }
        catch (AccessDenied denied) { route=message(Capability.CLARIFY,"当前账号没有查看这一项的权限。",false).outcome(BusinessCapabilities.Status.DENIED); }
      }
      if (route==null || route.mode()!=Mode.PUBLISH)
        route=message(Capability.CLARIFY,error.publicMessage()+"这项请求需要进一步确认。",true).outcome(BusinessCapabilities.Status.UNAVAILABLE);
      else answered=true;
      parts.add(new Work(clause,route));
    }
    return answered ? batch(question,parts) : null;
  }

  private Route diagnostic(TurnIntent.Decision decision,String question) {
    var hint=decision.diagnostic();
    String detail=hint.fragment().isEmpty()?"这项请求":"“"+hint.fragment()+"”";
    boolean clarify=decision.type()==Capability.CLARIFY;
    if (clarify && hint.reason()==TurnIntent.Gap.OBJECT) {
      if (hint.inputKind()!=null) {
        String context=hint.fragment().isEmpty() ? "" : "，以便确认“"+hint.fragment()+"”的指代";
        return message(Capability.CLARIFY,"请提供"+objectField(hint.inputKind())+context+"。",true);
      }
      if (desktopExecution && hint.candidateIds().size() == 1) {
        var read = capabilities.find(hint.candidateIds().getFirst()).map(BusinessCapabilities.Registration::definition);
        if (read.isPresent() && read.get().takesOneNamedObject() && !read.get().parameters().isEmpty())
          return registeredMissing(read.get(),"请提供" + read.get().parameters().getFirst() + "。",true);
      }
      var options=CapabilityClarification.objectQuestion(hint,question,capabilities.all());
      if (options.isPresent()) return message(Capability.CLARIFY,options.get(),true);
    }
    String message=switch (hint.reason()) {
      case OBJECT -> clarify ? (hint.fragment().isEmpty() ? "请说明要核对的对象，并提供名称或编号。" : "请补充“"+hint.fragment()+"”所指对象的名称或编号。")
          : "当前可查资料无法确定"+detail+"对应的业务对象。";
      case FILTER -> clarify ? "请说明"+detail+"限定的时间或查询范围。" : "现有查询接口不支持"+detail+"指定的筛选范围。";
      case METRIC -> clarify ? "请说明"+detail+"要按哪个指标或口径统计。" : "已有台账没有提供计算"+detail+"所需的指标或核算口径。";
      case RELATION -> clarify ? "请说明"+detail+"要核对哪两个对象之间的关系。" : "现有业务记录无法核实"+detail+"要求的关联关系。";
      case OPERATION -> decision.type()==Capability.UNSUPPORTED
          ? "当前已接通的业务查询无法核实"+detail+"，没有可据以作答的结果。"
          : "对话目前没有可执行"+detail+"的已登记操作。";
      case SOURCE -> clarify ? "请指出核对"+detail+"应以哪份资料为准。" : "当前可查资料缺少核对"+detail+"所需的来源。";
    };
    var domains=hint.candidateIds().stream().map(id->capabilities.all().definitions().stream().filter(d->d.id().equals(id))
        .findFirst().map(BusinessCapabilities.Definition::domain).orElse("")).filter(s->!s.isBlank() && !s.equals("对话")).distinct().toList();
    if (clarify && hint.reason()!=TurnIntent.Gap.OBJECT && domains.size()>1) message+=" 可选范围有"+String.join("、",domains)+"。";
    return message(decision.type(),message,true);
  }

  private Route missingBatchInput(Actor actor,List<TurnIntent.Step> steps,ContextTargets objects) {
    String literal=steps.getFirst().subject();
    if (literal.isEmpty()) return null;
    var catalog=capabilities.all();
    String kind=null;
    boolean chain=true;
    for (int i=0;i<steps.size();i++) {
      var step=steps.get(i);
      var read=catalog.find(step.capability()).filter(BusinessCapabilities.Definition::takesOneNamedObject).orElse(null);
      if (read==null || step.target()!=null || !literal.equals(step.subject())) return null;
      var input=read.targetKinds().getFirst();
      if (kind!=null && !kind.equals(input)) return null;
      kind=input;
      var source=step.binding();
      if (source==null) {
        if (!step.clause().contains(literal)) return null;
      } else if (source.use()!=TurnIntent.BindingUse.SUBJECT_LITERAL || source.sourceStep()<1 || source.sourceStep()>i
          || !steps.get(source.sourceStep()-1).clause().contains(literal)) return null;
      if (i>0 && (source==null || source.sourceStep()!=i)) chain=false;
    }
    if (!objects.match(actor,kind,literal).exactMiss()) return null;
    String question="请提供要查询的"+objectField(kind)+"。";
    var terminal=steps.getLast().definition();
    // A single registered consumer fed by all preceding reads can resume after the employee supplies the input.
    return chain && terminal!=null ? registeredMissing(terminal,question,true) : message(Capability.CLARIFY,question,true);
  }

  private Route planStep(Actor actor,TurnIntent.Step step,List<TurnIntent.Step> steps,List<Work> completed,
      List<Ref> refs,Turn last,String scene,List<Ref> prior,ContractProjectRequest.Anchor anchor,List<TurnIntent.Mention> mentions) {
    var proposal=step.decision();
    var type=proposal.type();
    var binding=step.binding();
    if (binding!=null && binding.use()==TurnIntent.BindingUse.CUSTOMER_OF_CONTRACT) {
      var origin=completed.get(binding.sourceStep()-1).route();
      List<Ref> evidence=origin.mode()==Mode.PUBLISH ? origin.candidate().sources()
          : origin.mode()==Mode.HYBRID ? java.util.stream.Stream.concat(origin.references().stream(),origin.evidence().stream()).toList() : List.of();
      var related=evidence.isEmpty() ? Optional.<ResourceContexts.CustomerRelation>empty() : resources.relatedCustomer(actor,evidence);
      if (related.isEmpty())
        return ask(Capability.CUSTOMER,"前一项没有确定唯一可读取的签约客户，请提供客户名称或编号。");
      var link=related.get();
      if (mentionsInStep(actor,step.clause(),refs).stream().anyMatch(ref->!ref.equals(link.customer()) && !link.references().contains(ref)))
        return ask(Capability.CUSTOMER,"本项指定的档案与合同登记签约方不同，请确认要查哪一个客户。");
      if (step.recordProjection()==TurnIntent.RecordProjection.CUSTOMER_IDENTITY)
        return customerIdentity(actor,link.customer(),link.references());
      var route=resource(actor,Capability.CUSTOMER,"",List.of(link.customer()),null,false,step.clause(),step.recordProjection());
      if (route.mode()!=Mode.HYBRID) return route;
      return route.withRelationEvidence(link.references());
    }
    if (binding!=null && binding.use()==TurnIntent.BindingUse.SUBJECT_LITERAL) {
      var origin=steps.get(binding.sourceStep()-1);
      String literal=step.subject();
      if (!origin.clause().contains(literal) || !(literal.equals(origin.subject())
          || mentions.stream().anyMatch(m->literal.equals(m.literal()))))
        return ask(type,"请补充本项查询对象的登记名称或编号。");
      // Only the spelling is reused. Each domain looks up its own record as the current employee.
      if (!refs.isEmpty() && resources.labels(actor,refs).stream().anyMatch(label -> label.reference().kind().equals(type.name())
          && !literal.equalsIgnoreCase(label.title()) && !literal.equalsIgnoreCase(label.detail())))
        return ask(type,"当前引用和前一项使用了不同对象，请确认本项要核对谁。");
      return planPart(actor,step.clause(),List.of(),null,true,scene,List.of(),proposal,false,null);
    }
    boolean priorSelection=step.contractSelection()!=null && step.contractSelection().scope()==TurnIntent.ContractScope.PREVIOUS;
    if (type!=Capability.LINK_PROJECT && type!=Capability.LINKED_PROJECTS && !priorSelection)
      return planPart(actor,step.clause(),refs,last,true,scene,prior,proposal,false,anchor);
    if (binding==null && !refs.isEmpty())
      return planPart(actor,step.clause(),refs,last,true,scene,prior,proposal,false,anchor);

    ContractInput source=null;
    if (binding!=null && binding.sourceStep()>0) {
      source=contractSource(actor,completed.get(binding.sourceStep()-1).route());
      if (source==null) return ask(type,"前一项没有确定唯一可读取的合同，请指定要使用的合同。");
    } else {
      var candidates=completed.stream().map(Work::route).filter(r -> r.capability()==Capability.LATEST_CONTRACT
          || r.capability()==Capability.HIGHEST_CONTRACT || r.capability()==Capability.CONTRACT
          || r.capability()==Capability.CLARIFY || r.capability()==Capability.UNSUPPORTED).toList();
      if (!candidates.isEmpty()) {
        if (binding!=null || candidates.size()!=1) return ask(type,"本轮提到了多个可能的来源，请指出要使用哪份合同。");
        source=contractSource(actor,candidates.getFirst());
        if (source==null) return ask(type,"本轮尚未确定可读取的合同，请指定要使用的合同。");
      } else if (last!=null && !last.parts().isEmpty()) {
        source=priorContractInput(actor,last);
        if (source==null) return ask(type,"上轮没有唯一可核实的合同，请引用其中一份。");
      }
    }
    if (source==null)
      return planPart(actor,step.clause(),refs,last,true,scene,prior,proposal,false,anchor);
    var target=source.contract();
    var explicit=mentionsInStep(actor,step.clause(),refs);
    if (explicit.stream().anyMatch(ref->!ref.equals(target)))
      return ask(type,"前一项的合同依据与本项指定的档案不一致，请确认要使用的合同。");
    var context=new Turn("",null,"","",null,java.time.Instant.EPOCH,source.references());
    return planPart(actor,step.clause(),List.of(),context,true,scene,List.of(),proposal,false,null);
  }

  private List<Ref> mentionsInStep(Actor actor,String clause,List<Ref> selected) {
    var references=new ArrayList<>(selected);
    for (var label:mentions.discover(actor,clause,selected).named()) references.add(label.reference());
    return references;
  }

  private record ContractInput(Ref contract,List<Ref> references) {}

  private ContractInput contractSource(Actor actor,Route route) {
    if (route.mode()==Mode.PUBLISH) return contractInput(actor,route.candidate().sources());
    if (route.mode()!=Mode.HYBRID || route.capability()!=Capability.CONTRACT) return null;
    var sources=new ArrayList<>(route.references());
    sources.addAll(route.evidence());
    return contractInput(actor,sources);
  }

  private ContractInput contractInput(Actor actor,List<Ref> sources) {
    if (sources.size()==1 && ContractRegisterQuestion.SOURCE.equals(sources.getFirst().kind()) && register!=null)
      return register.singleContract(actor,sources.getFirst().id())
          .map(id->new ContractInput(new Ref("CONTRACT",id),sources)).orElse(null);
    var roots=sources.stream().filter(r->"CONTRACT".equals(r.kind())).toList();
    if (roots.size()!=1 || sources.stream().noneMatch(r->BusinessEvidence.proves(r,roots.getFirst()))
        || resources.authorized(actor,sources).size()!=sources.size()) return null;
    return new ContractInput(roots.getFirst(),List.copyOf(sources));
  }

  private ContractInput priorContractInput(Actor actor,Turn previous) {
    ContractInput selected=null;
    for (var leaf:previous.parts()) {
      var input=contractInput(actor,leaf.references());
      if (input==null) continue;
      if (selected!=null && !input.contract().equals(selected.contract())) return null;
      selected=input;
    }
    return selected;
  }

  private Route selectedContract(Actor actor,String clause,TurnIntent.Decision decision,List<Label> named,
      List<Label> selected,Ref previous,boolean inheritedLiteral) {
    var selection=decision.contractSelection();
    var query=selection.query();
    if (register==null) return message(Capability.UNSUPPORTED,"合同台账查询服务当前不可用。",true).outcome(BusinessCapabilities.Status.UNAVAILABLE);
    if (!ContractRegisterQuestion.acceptsSemanticOrder(selection.orderText(),clause,decision.subject(),query))
      return message(Capability.UNSUPPORTED,"合同台账可以按签订日期取最近一份。指定的排序或筛选条件无法按这一口径核对。",true);
    return switch (selection.scope()) {
      case COMPANY -> {
        if (!named.isEmpty() || !selected.isEmpty()) {
          String scopeSource=clause;
          for (var label : java.util.stream.Stream.concat(named.stream(),selected.stream()).distinct().toList())
            for (var term : List.of(label.title(),label.detail()==null ? "" : label.detail()))
              if (!term.isBlank()) scopeSource=scopeSource.replace(term," ");
          if (selection.scopeText().isBlank() || !scopeSource.contains(selection.scopeText()))
            yield message(Capability.CLARIFY,"要查整个公司台账，还是限于这次提到的业务对象？",true);
        }
        yield latestContract(actor,query,null,true);
      }
      case CUSTOMER -> {
        var literal=decision.subject();
        var role=ContractRegisterQuestion.customerRole(clause);
        if (literal.isBlank() && named.isEmpty() && selected.size()==1 && "CUSTOMER".equals(selected.getFirst().reference().kind())) {
          var customer=selected.getFirst().reference();
          if (!resources.authorized(actor,List.of(customer)).contains(customer))
            yield message(Capability.CLARIFY,"用户所引用的客户资料已不可访问。",true);
          yield latestContract(actor,query.bound(new ContractCustomer(customer.id(),role,"")),null,true);
        }
        if (customers==null || literal.isBlank() || !clause.contains(literal) && !inheritedLiteral)
          yield message(Capability.CLARIFY,"请提供签约客户的 CRM 登记姓名、单位名称或编号。",true);
        var candidates=named.stream().filter(label->"CUSTOMER".equals(label.reference().kind())).toList();
        var matching=candidates.stream().filter(label->literal.equalsIgnoreCase(label.title())||literal.equalsIgnoreCase(label.detail())).toList();
        if (candidates.size()>1 || !candidates.isEmpty() && matching.isEmpty())
          yield message(Capability.CLARIFY,"本句涉及多个可能的签约对象，请指出合同对应的客户。",true);
        if (matching.size()==1)
          yield latestContract(actor,query.bound(new ContractCustomer(matching.getFirst().reference().id(),role,"")),null,true);
        yield customerContract(actor,new ContractCustomer.Lookup(literal,role,query));
      }
      case PREVIOUS -> {
        if (previous==null || !named.isEmpty() || !selected.isEmpty())
          yield message(Capability.CLARIFY,"当前没有唯一且可核对的上轮合同，请提供合同名称或编号。",true);
        yield latestContract(actor,query,previous,true);
      }
    };
  }

  private Route registered(Actor actor, String clause, String subject, List<Ref> refs,
      BusinessCapabilities.Registration handler, boolean interpreted) {
    return registered(actor,clause,subject,refs,handler,interpreted,false);
  }

  private static Route registeredMissing(BusinessCapabilities.Definition definition, String question, boolean interpreted) {
    var pending = new Candidate(question,null,false,null,definition.id(),List.of());
    return new Route(Mode.PUBLISH,interpreted ? Strategy.HYBRID : Strategy.LOCAL,Capability.REGISTERED,pending,
        List.of(),List.of(),null,List.of(),definition.id(),BusinessCapabilities.Status.NEEDS_INPUT);
  }

  private Route registered(Actor actor, String clause, String subject, List<Ref> refs,
      BusinessCapabilities.Registration handler, boolean interpreted, boolean inheritedLiteral) {
    return registered(actor,clause,subject,refs,handler,interpreted,inheritedLiteral,null,List.of());
  }

  private Route registered(Actor actor, String clause, String subject, List<Ref> refs,
      BusinessCapabilities.Registration handler, boolean interpreted, boolean inheritedLiteral, ContextTargets.Bound binding,
      List<Ref> reviewHistory) {
    var definition = handler.definition();
    if (binding == null && !subject.isEmpty() && definition.takesOneNamedObject()) {
      String kind = definition.targetKinds().getFirst();
      var targets = verifier.targets();
      var match = inheritedLiteral || clause.contains(subject) ? targets.match(actor,kind,subject) : null;
      var bound = match == null ? null : match.bound();
      String field = definition.parameters().isEmpty() ? "准确名称或编号" : definition.parameters().getFirst();
      if (match != null && match.exactMiss() && !reviewHistory.isEmpty()) {
        var previous = targets.resolve(actor,new TurnIntent.Target(TurnIntent.TargetSource.PREVIOUS,kind),List.of(),reviewHistory);
        if (previous != null) {
          var choice = interpreter.reviewObjectSource(actor,new TurnIntent.ObjectSourceReview(clause,subject,definition.id(),kind),desktopInference);
          if (choice == TurnIntent.ObjectSourceChoice.PREVIOUS) bound = previous;
          if (choice == TurnIntent.ObjectSourceChoice.ASK)
            return registeredMissing(definition,"请确认本次要查的对象，并提供" + field + "。",interpreted);
        }
      }
      if (bound == null) {
        return registeredMissing(definition, "在当前可读资料中无法唯一核对「" + subject + "」，请提供" + field + "。", interpreted);
      }
      var entity = bound.entity();
      if (refs.stream().anyMatch(ref -> ref.kind().equals(kind) && !ref.equals(entity)))
        return message(Capability.CLARIFY, "输入中点名的对象与所选档案不同，请确认要查询的对象。", interpreted);
      refs = refs.stream().filter(ref -> !ref.equals(entity)).toList();
      binding = bound;
      subject = "";
    }
    var target = binding == null ? null : binding.entity();
    var result = handler.prepare(new BusinessCapabilities.Request(actor,clause,subject,refs,inheritedLiteral,target));
    if (target == null && refs.isEmpty() && definition.takesOneNamedObject() && result.status() == BusinessCapabilities.Status.NEEDS_INPUT)
      return registeredMissing(definition,result.text(),interpreted);
    var candidate = new Candidate(result.text(),null,false,null,null,result.references(),List.of(),false,result.draft());
    if (binding != null) candidate = candidate.requiring(binding.evidence());
    return new Route(Mode.PUBLISH,interpreted ? Strategy.HYBRID : Strategy.LOCAL,Capability.REGISTERED,candidate,
        List.of(),List.of(),null,List.of(),handler.definition().id(),result.status());
  }

  private Route targeted(Actor actor,String question,TurnIntent.Decision decision,List<Ref> selected,List<Ref> history) {
    var capability = decision.type();
    var definition = capabilities.all().find(decision.capability()).orElseThrow(TurnIntent.Unavailable::new);
    if (!definition.targetKinds().contains(decision.target().kind()) || verifier == null) throw new TurnIntent.InvalidProposal();
    var bound = verifier.targets().resolve(actor,decision.target(),selected,history);
    if (bound == null) {
      String field = objectField(decision.target().kind());
      String clarify = "当前上下文没有唯一、可核实的查询对象，请提供" + field + "。";
      if (capability == Capability.REGISTERED && definition.takesOneNamedObject())
        return registeredMissing(definition,clarify,true);
      return message(Capability.CLARIFY,clarify,true);
    }
    Route route;
    if (capability == Capability.REGISTERED) {
      var handler = capabilities.find(definition.id()).orElseThrow(TurnIntent.Unavailable::new);
      return registered(actor,question,"",List.of(),handler,true,false,bound,List.of());
    } else if (capability == Capability.PERSON) {
      route = publish(capability,new Candidate(new DirectoryQuestion(DirectoryQuestion.Kind.PERSON_ID,bound.entity().id())),true);
    } else {
      route = resource(actor,capability,"",List.of(bound.entity()),null,false,question,decision.recordProjection());
    }
    var evidence = route.evidence();
    var candidate = route.candidate();
    if (candidate != null) candidate = candidate.requiring(bound.evidence());
    else evidence = java.util.stream.Stream.concat(evidence.stream(),bound.evidence().stream()).distinct().toList();
    return new Route(route.mode(),route.strategy(),route.capability(),candidate,route.references(),evidence,route.lookup(),
        route.work(),route.registeredId(),route.outcome(),route.relationEvidence());
  }

  private static String objectField(String kind) {
    return switch (kind) {
      case "EMPLOYEE" -> "员工姓名或编号";
      case "PROJECT" -> "项目名称或引用";
      case "CONTRACT" -> "合同名称或编号";
      case "CUSTOMER" -> "客户名称或编号";
      default -> throw new TurnIntent.InvalidProposal();
    };
  }

  private Route ledgerSelection(Actor actor, RankedLedgerQuestion query, Ref source) {
    try {
      var result = resources.primary(actor, source);
      String heading = source.equals(query.source) ? query.title : "指定签订期间的最高金额合同";
      return publish(query.capability, new Candidate("**" + heading + "**\n" + result.text(),
          null, false, null, null, List.of(ResourceContexts.primaryEvidence(result))), true);
    } catch (AgentConversations.Missing | AccessDenied denied) {
      return message(query.capability, query.title + "：当前账号无法核验这项台账。", true);
    }
  }

  private Route prepareProjectLink(Actor actor, List<Ref> refs, Turn last, List<Label> named, boolean interpreted) {
    var contractRefs = new java.util.LinkedHashSet<Ref>();
    for (var ref : refs) if ("CONTRACT".equals(ref.kind())) contractRefs.add(ref);
    for (var label : named) if ("CONTRACT".equals(label.reference().kind())) contractRefs.add(label.reference());
    try {
      if (contractRefs.isEmpty() && refs.isEmpty() && named.isEmpty() && last != null) {
        if (!last.parts().isEmpty()) {
          var source=priorContractInput(actor,last);
          if (source!=null) contractRefs.add(source.contract());
        } else if (last.references().size() == 1 && ContractRegisterQuestion.SOURCE.equals(last.references().getFirst().kind()) && register != null) {
          register.singleContract(actor, last.references().getFirst().id()).ifPresent(id -> contractRefs.add(new Ref("CONTRACT", id)));
        } else if (last.actionDraft() != null && last.actionDraft().kind().equals("CONTRACT_PROJECT")) {
          contractRefs.add(new Ref("CONTRACT", last.actionDraft().fields().get("contractId")));
        } else {
          var topic = previous(actor, last.references(), "");
          if (topic != null && topic.capability() == Capability.CONTRACT && topic.resource() != null) contractRefs.add(topic.resource());
        }
      }
      if (contractRefs.size() == 1) {
        var contracts = resources.labels(actor, List.copyOf(contractRefs));
        if (contracts.size() == 1) return publish(Capability.LINK_PROJECT, Candidate.linkContract(contracts.getFirst()), interpreted);
      }
    } catch (AgentConversations.Missing | AccessDenied unavailable) {
      return message(Capability.LINK_PROJECT, "刚才的合同依据已变化，请重新查询或引用要办理的合同。", interpreted);
    }
    return message(Capability.LINK_PROJECT, "请在对话中引用要关联的那一份合同，我会列出可选项目。", interpreted);
  }

  private Route projectsOnContract(Actor actor, List<Ref> explicit, List<Label> named, Turn last,
                                   List<Ref> previousRefs, Ref ledger, boolean interpreted) {
    var targets = new java.util.LinkedHashSet<>(explicit);
    named.forEach(label -> targets.add(label.reference()));
    var clarify = message(Capability.CLARIFY, "请指定一份可核对的合同，以便查看它已确认关联的项目和进度。", interpreted);
    if (targets.isEmpty()) {
      var roots = previousRefs.stream().filter(ref -> "CONTRACT".equals(ref.kind())).distinct().toList();
      if (roots.isEmpty() && ledger != null)
        return latestContract(actor, new ContractRegisterQuestion(false, false).withProjects(), ledger, interpreted);
      if (roots.size() != 1 || previousRefs.stream().anyMatch(ref -> ContractRegisterQuestion.SOURCE.equals(ref.kind()))) return clarify;
      var source = last != null && !last.parts().isEmpty() ? priorContractInput(actor, last) : contractInput(actor, previousRefs);
      if (source == null) return clarify;
      targets.add(source.contract());
    }
    if (targets.size() != 1 || !"CONTRACT".equals(targets.getFirst().kind())) return clarify;
    var contract = targets.getFirst();
    var field = RecordField.LINKED_PROJECTS;
    try {
      var result = resources.field(actor, contract, field);
      if (result.isPresent()) {
        var value = result.get();
        return publish(Capability.LINKED_PROJECTS, new Candidate(value.text(), null, false, null, null,
            List.of(contract, BusinessEvidence.fieldReference(value, field))), interpreted);
      }
    } catch (AgentConversations.Missing | AccessDenied hidden) { /* No projection visible for this contract. */ }
    return message(Capability.LINKED_PROJECTS, "当前账号无法核对这份合同的项目关联。", interpreted);
  }

  private Route linkedProgress(Actor actor, ContractProjectRequest.Anchor anchor) {
    var receipt = anchor.receipt();
    try {
      var result = resources.primary(actor, receipt);
      return publish(Capability.LINKED_PROJECTS, new Candidate(result.text(), null, false, null, null,
          List.of(anchor.contract(), receipt, BusinessEvidence.primaryReference(result))), false);
    } catch (AgentConversations.Missing unavailable) {
      return message(Capability.LINKED_PROJECTS, "当前无法核对这次关联的项目，请重新打开办理卡查看。", false);
    }
  }

  private Route customerContract(Actor actor, ContractCustomer.Lookup lookup) {
    var exact = customers.exact(actor, lookup.literal());
    if (exact.size() > 1) return chooseCustomer(exact);
    if (exact.size() == 1) return latestContract(actor, lookup.query().bound(
        new ContractCustomer(exact.getFirst().id(), lookup.role(), "")), null, true);
    if (lookup.literal().length() > 64) return message(Capability.CLARIFY, "当前可见档案没有这个客户名，请提供客户编号。", true);
    return new Route(Mode.GROUND, Strategy.HYBRID, Capability.LATEST_CONTRACT, null, List.of(), List.of(), lookup);
  }

  private static Route chooseCustomer(List<ContractCustomer.Identity> choices) {
    String names = choices.stream().limit(8).map(c -> c.name() + "（" + c.number() + "）")
        .collect(java.util.stream.Collectors.joining("、"));
    return message(Capability.CLARIFY, "匹配到多个当前可见的客户：" + names + "。请用客户编号指定一位，再查其合同。", true);
  }

  Route matchCustomer(Actor actor, ContractCustomer.Lookup lookup, List<ContractCustomer.Suggestion> suggestions,
                      boolean available, boolean overflow) {
    return matchCustomer(actor, lookup, suggestions, available, overflow, true);
  }

  private Route matchCustomer(Actor actor, ContractCustomer.Lookup lookup, List<ContractCustomer.Suggestion> suggestions,
                              boolean available, boolean overflow, boolean interpreted) {
    if (customers == null || suggestions == null || suggestions.size() > 12 || suggestions.stream().anyMatch(s -> s == null
        || s.id() == null || !s.id().matches("[a-zA-Z0-9_-]{1,128}") || s.matchKind() == null
        || !List.of("EXACT","ALIAS","HOMOPHONE","NEAR_PHONETIC").contains(s.matchKind())))
      throw new IllegalArgumentException("客户候选无效");
    var exact = customers.exact(actor, lookup.literal());
    if (exact.size() > 1) return chooseCustomer(exact);
    if (exact.size() == 1) return latestContract(actor, lookup.query().bound(
        new ContractCustomer(exact.getFirst().id(), lookup.role(), "")), null, interpreted);
    if (!available || overflow) return message(Capability.CLARIFY, !available
        ? "客户姓名索引暂不可用。请提供 CRM 登记姓名或编号。" : "近音客户候选较多，请补充客户编号。", true);
    var visible = new ArrayList<ContractCustomer.Identity>();
    for (var id : suggestions.stream().map(ContractCustomer.Suggestion::id).distinct().toList()) {
      try { visible.add(customers.visible(actor, id)); }
      catch (AgentConversations.Missing | AccessDenied hidden) { /* Recheck each proposed ID under this reader. */ }
    }
    if (visible.isEmpty()) return message(Capability.CLARIFY, "当前可见的客户档案中没有找到“" + lookup.literal() + "”。请核对登记姓名或客户编号。", true);
    if (visible.size() > 1) return chooseCustomer(visible);
    return latestContract(actor, lookup.query().bound(new ContractCustomer(visible.getFirst().id(), lookup.role(), lookup.literal())), null, interpreted);
  }

  private Route latestContract(Actor actor, ContractRegisterQuestion query, Ref previous, boolean interpreted) {
    try {
      if (previous != null && resources.authorized(actor, List.of(previous)).isEmpty())
        return message(Capability.LATEST_CONTRACT, "上次查询的合同依据已变化，请重新查询最近签订的合同。", interpreted);
      if (previous != null) {
        var previousQuery = ContractRegisterQuestion.fromKey(previous.id().split("#", 2)[0]);
        if (previousQuery == null) return message(Capability.CLARIFY, "请重新核对要查询的合同。", interpreted);
        query = query.inPeriod(previousQuery.period()).bound(previousQuery.customer());
      }
      var answer = register.answer(actor, query);
      var source = answer.label().reference();
      if (previous != null && !ContractRegisterQuestion.sameSelection(previous.id(), source.id()))
        return message(Capability.LATEST_CONTRACT, "两次查询期间合同台账已变化，请重新核对最近签订的合同。", interpreted);
      return publish(query.projects() ? Capability.LINKED_PROJECTS : Capability.LATEST_CONTRACT, new Candidate(answer.text(), null, false, null, null, List.of(source)), interpreted);
    } catch (AccessDenied unavailable) {
      return message(Capability.LATEST_CONTRACT, "当前账号没有查看这项合同资料的权限。", interpreted).outcome(BusinessCapabilities.Status.DENIED);
    } catch (AgentConversations.Missing missing) {
      return message(Capability.LATEST_CONTRACT, "客户或合同依据已变化，请重新查询。", interpreted);
    }
  }

  private static Route managerScopeUnavailable(boolean interpreted) {
    return message(Capability.UNSUPPORTED, "当前部门档案只能核实本公司现任负责人，无法核实你问的范围。", interpreted);
  }

  private static boolean isStatistics(Capability cap) {
    return cap == Capability.COUNT || cap == Capability.ROSTER || cap == Capability.DEPT_COUNT || cap == Capability.DEPT_ROSTER;
  }
  private static Route statistics(String question, Capability cap, String subject, Topic previous, boolean interpreted) {
    return statistics(question,cap,subject,previous,interpreted,false);
  }

  private static Route statistics(String question, Capability cap, String subject, Topic previous, boolean interpreted, boolean ownEmployer) {
    boolean roster = cap == Capability.ROSTER || cap == Capability.DEPT_ROSTER;
    boolean continuation = (subject == null || subject.isEmpty()) && !DirectoryRequestScope.unsupported(question)
        && !question.matches("(?s).*(?:全公司|本公司|全体|全员|全司|单位|员工总数|部门|处室|中心|办公室|项目组|只限|只算|只看).*")
        && (DirectoryQuestion.requestsPreviousNames(question)
            || question.matches("(?s).*(?:刚才那个数|刚才那些|这些人|他们(?:都|有|是|的)|上面(?:那个数|这些人)|那(?:一共|总共|有)?几[个位名]).*"));
    if (continuation) {
      if (previous == null || !isStatistics(previous.capability))
        return message(Capability.CLARIFY, "你指的是哪一组人员？可以说全公司，或给出部门名称。", interpreted);
      boolean scoped = previous.capability == Capability.DEPT_COUNT || previous.capability == Capability.DEPT_ROSTER;
      var kind = scoped ? (roster ? DirectoryQuestion.Kind.DEPT_ROSTER : DirectoryQuestion.Kind.DEPT_COUNT)
          : (roster ? DirectoryQuestion.Kind.ROSTER : DirectoryQuestion.Kind.COUNT);
      var continued = new DirectoryQuestion(kind, scoped ? previous.subject : null);
      return publish(directoryType(continued), new Candidate(continued), interpreted);
    }
    var scope = DirectoryRequestScope.forStatistics(question, subject == null ? "" : subject,ownEmployer);
    if (scope.area() == DirectoryRequestScope.Area.UNSUPPORTED)
      return message(Capability.UNSUPPORTED, "工作通讯录只提供当前在职人员及主归属部门，无法核实你指定范围的人数或名单。", interpreted);
    boolean dept = scope.area() == DirectoryRequestScope.Area.DEPARTMENT || cap == Capability.DEPT_COUNT || cap == Capability.DEPT_ROSTER;
    String department = scope.department();
    if (dept && (department == null || department.isBlank())) {
      if (previous != null && (previous.capability == Capability.DEPT_ROSTER || previous.capability == Capability.DEPT_COUNT
          || previous.capability == Capability.MANAGER) && !previous.subject.isBlank()) department = previous.subject;
      else return ask(roster ? Capability.DEPT_ROSTER : Capability.DEPT_COUNT, "你要核对哪个部门的在职人员？");
    }
    var kind = dept ? (roster ? DirectoryQuestion.Kind.DEPT_ROSTER : DirectoryQuestion.Kind.DEPT_COUNT)
        : (roster ? DirectoryQuestion.Kind.ROSTER : DirectoryQuestion.Kind.COUNT);
    // When only the employer is unclear, the selected directory can still supply a fact
    // explicitly restricted to the current company. Never attribute it to a third party.
    if (!dept && ownEmployer && DirectoryRequestScope.hasAmbiguousEmployer(question))
      kind = roster ? DirectoryQuestion.Kind.OWN_COMPANY_ROSTER : DirectoryQuestion.Kind.OWN_COMPANY_COUNT;
    var query = new DirectoryQuestion(kind, dept ? department : null);
    return publish(directoryType(query), new Candidate(query), interpreted);
  }

  private static Route batch(String question, List<Work> work) {
    boolean singleLine = question.matches("(?s).*(?:放|列|写|摆|排|合并|汇总|连)(?:在|到|成|同)?一行.*");
    var parts = work.stream().map(Work::route).map(r -> r.mode() == Mode.PUBLISH ? r.candidate()
        : new Candidate("此项需在工作台单独核对。")).toList();
    var strategy = work.stream().anyMatch(w -> w.route().strategy() != Strategy.LOCAL) ? Strategy.HYBRID : Strategy.LOCAL;
    return new Route(Mode.PUBLISH,strategy,Capability.BATCH,Candidate.batch(parts,singleLine),List.of(),List.of(),
        null,List.copyOf(work),null,null);
  }

  private static String literalIn(String text, String candidate) {
    if (candidate == null || candidate.isBlank() || candidate.equals("未填写")) return "";
    for (int i=0; i + candidate.length() <= text.length(); i++)
      if (text.regionMatches(true, i, candidate, 0, candidate.length())) return text.substring(i, i + candidate.length());
    return "";
  }

  // Drafting a communication does not imply logging an interview or performing the mentioned transaction.
  static boolean draftOnly(String text) {
    if (!text.matches("(?s).*(?:拟|撰写|草拟|起草|写|润色|改写)(?:一|个|条|段|封|份|则|好|一下|给|点|成|些|出)*.{0,26}(?:短信|邮件|信函|催款函|通知|话术|文案|消息|询问句|措辞).*")) return false;
    String positive = text.replaceAll("(?:先别|不要|请勿|不必|不用|别|不需要)(?:给|替|向)?[^，,。；;！!？?]{0,26}(?:发(?:送|出|消息|给)?|写入|登记|执行|修改|保存|提交|更新)[^，,。；;！!？?]{0,8}", "");
    return !positive.matches("(?s).*(?:发给|发送给|发出去|并发|并送|并将|顺便登记|然后登记|并登记|并保存|并提交|同时更新|发送邮件|发送短信|直接发|立即发).*");
  }

  private static boolean textTransformation(String text) {
    return quotedTask(text) || text.matches("(?s).*(?:翻译|复述|改写成|润色|续写|只写示例|虚构|假设|编个故事).*");
  }
  private static boolean requestsStateTransition(String text) {
    return !textTransformation(text) && !text.matches("(?s).*(?:备注里|在备注中|仅做备注|只做备注).*")
        && text.matches("(?s).*(?:状态|阶段|工序|进度).{0,35}(?:改成|改为|改回|改到|标为|切换|设为|调为|变更为).*");
  }

  private static boolean explicitlyCurrentContract(String text) {
    // Only domain-specific fields or an explicit reference to this contract qualify. Cross-domain tasks go to the interpreter.
    if (text.matches("(?s).*(?:员工|部门|市场部|项目|客户档案|客户资料|花名册|名单|公司.{0,5}(多少|几个人)).*")) return false;
    return text.matches("(?s).*(?:本合同|该合同|这份合同|这个合同|验收日期|交付日期|签订日期|履约节点|尾款|质保金|含税金额|付款期限|合同总价|实际验收).*");
  }

  private static List<Ref> effectiveRefs(List<Ref> explicit, Topic previous, String kind) {
    if (!explicit.isEmpty() || previous == null || previous.resource == null || !kind.equals(previous.resource.kind())) return explicit;
    return List.of(previous.resource);
  }

  private Optional<Route> fieldAnswer(Actor actor, String question, Label label, boolean interpreted) {
    var request = RecordFieldQuestion.select(question,label);
    if (request.isEmpty()) return Optional.empty();
    var ref = label.reference();
    var capability = Capability.valueOf(ref.kind());
    var field = request.get().field();
    try {
      return resources.field(actor,ref,field).filter(request.get()::matches).map(value ->
          publish(capability,new Candidate(value.text(),null,false,null,null,
              List.of(ref,BusinessEvidence.fieldReference(value,field))),interpreted));
    } catch (AgentConversations.Missing | AccessDenied unavailable) {
      return Optional.of(message(capability,"当前账号无法读取这份资料。",interpreted));
    }
  }

  private Route resource(Actor actor, Capability capability, String subject, List<Ref> refs, Topic previous, boolean direct, String question) {
    return resource(actor,capability,subject,refs,previous,direct,question,null);
  }

  private Route resource(Actor actor, Capability capability, String subject, List<Ref> refs, Topic previous, boolean direct,
      String question,TurnIntent.RecordProjection projection) {
    String kind = capability.name();
    var selected = effectiveRefs(refs, previous, kind).stream().filter(r -> kind.equals(r.kind())).distinct().toList();
    Ref target;
    mailuo.workbench.ai.conversation.api.ResourceContext.Summary root = null;
    if (!subject.isEmpty()) {
      root = lookup.lookup(actor, kind, subject);
      target = root.label().reference();
    }
    else if (selected.size() == 1) target = selected.getFirst();
    else return ask(capability, "请给出要查询的名称或编号，或引用一份具体资料。");
    try {
      if (projection==TurnIntent.RecordProjection.CUSTOMER_IDENTITY && capability==Capability.CUSTOMER)
        return customerIdentity(actor,target,List.of());
      if (RecordFieldQuestion.mightMatch(kind,question)) {
        var label = root == null ? resources.labels(actor,List.of(target)).stream().findFirst()
            .orElseThrow(AgentConversations.Missing::new) : root.label();
        var answer = fieldAnswer(actor,question,label,true);
        if (answer.isPresent()) return answer.get();
      }
      if (root == null) root = resources.primary(actor, target);
    } catch (AgentConversations.Missing | AccessDenied unavailable) {
      return message(capability, "当前账号无法读取这份资料。", !direct);
    }
    var evidence = List.of(ResourceContexts.primaryEvidence(root));
    if (direct) {
      var sources = new ArrayList<Ref>();
      sources.add(target);
      sources.addAll(evidence);
      return publish(capability, new Candidate(root.text(), null, false, null, null, List.copyOf(sources)), false);
    }
    return new Route(Mode.HYBRID, Strategy.HYBRID, capability, null, List.of(target), evidence);
  }

  private Route customerIdentity(Actor actor,Ref customer,List<Ref> supporting) {
    var field=mailuo.workbench.ai.conversation.api.RecordField.CUSTOMER_IDENTITY;
    var read=resources.field(actor,customer,field);
    if (read.isEmpty()) return message(Capability.CUSTOMER,"当前无法核实这份客户档案的登记身份。",true)
        .outcome(BusinessCapabilities.Status.UNAVAILABLE);
    var canonical=read.get();
    var sources=new java.util.LinkedHashSet<Ref>(supporting);
    sources.add(customer);
    sources.add(BusinessEvidence.fieldReference(canonical,field));
    return publish(Capability.CUSTOMER,new Candidate(canonical.text(),null,false,null,null,List.copyOf(sources)),true);
  }

  private Topic previous(Actor actor, List<Ref> refs, String question) {
    if (refs.isEmpty()) return null;
    if (refs.size() == 1 && ContractRegisterQuestion.SOURCE.equals(refs.getFirst().kind()))
      return new Topic(Capability.LATEST_CONTRACT, "", null);
    // Only server-published facts or a revalidated evidence snapshot may establish an implicit subject.
    var direct = refs.stream().filter(r -> DirectoryQuestion.SOURCE.equals(r.kind()) || PrepareTurn.AMOUNT_SOURCE.equals(r.kind())).distinct().toList();
    var roots = refs.stream().filter(r -> List.of("PROJECT", "CONTRACT", "CUSTOMER").contains(r.kind())).distinct().toList();
    boolean provenResource = !roots.isEmpty() && refs.stream().anyMatch(r -> "BUSINESS_EVIDENCE".equals(r.kind()));
    if (provenResource && !direct.isEmpty()) {
      // A composite answer has no single default subject. “它的进度” and “分别是谁” refer to different sources.
      boolean asksAboutPeople = DirectoryQuestion.requestsPreviousNames(question)
          || question.matches("(?s).*(?:部门|员工|人员名单|这些人|负责人|同事).*");
      if (!asksAboutPeople && (TurnObjectBinding.refersToCurrent(question)
          || question.matches("(?s).*(?:项目|合同|客户|进度|工序|付款|交付|阻塞|材料).*"))) direct = List.of();
      else if (!asksAboutPeople) return null;
    }
    if (direct.size() > 1) return null;
    if (direct.size() == 1) {
      var ref = direct.getFirst();
      if (resources.authorized(actor, List.of(ref)).isEmpty()) return null;
      String key = ref.id();
      if (PrepareTurn.AMOUNT_SOURCE.equals(ref.kind())) {
        int separator = key.indexOf(':');
        return separator < 1 ? null : new Topic(Capability.AMOUNT, "", new Ref("PROJECT", key.substring(0, separator)));
      }
      var query = DirectoryQuestion.fromSourceKey(key);
      if (query != null) return new Topic(directoryType(query), query.department() == null ? "" : query.department(), null);
    }
    if (!provenResource || roots.size() != 1 || resources.authorized(actor, refs).size() != refs.size()) return null;
    var root = roots.getFirst();
    var capability = switch (root.kind()) { case "PROJECT" -> Capability.PROJECT; case "CONTRACT" -> Capability.CONTRACT;
      case "CUSTOMER" -> Capability.CUSTOMER; default -> (Capability) null; };
    return capability == null ? null : new Topic(capability, "", root);
  }
}
