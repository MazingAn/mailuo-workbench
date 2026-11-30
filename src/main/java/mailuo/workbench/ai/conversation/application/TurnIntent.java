package mailuo.workbench.ai.conversation.application;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import mailuo.workbench.ai.conversation.api.ResourceContext.Summary;
import mailuo.workbench.platform.identity.api.Actor;

/** Semantic decisions select an implemented capability. Only its executor may read or change business state. */
public final class TurnIntent {
  private TurnIntent() {}
  public static final int MAX_STEPS = 8;

  public enum Capability {
    BATCH("facts.batch", false, "按原文顺序处理独立的查询、待确认办理和需澄清事项"),
    REGISTERED("business.registered", true, "已注册的领域执行器"),
    COUNT("employee.count", false, "当前本公司在职人数，仅数字"),
    ROSTER("employee.roster", false, "当前本公司全体员工姓名，含人数；按部门、岗位或历史筛选不在此能力内"),
    DEPT_COUNT("department.count", true, "本公司一个具体部门按当前主归属统计在职人数，参数为部门原称；不含兼职或下属部门"),
    DEPT_ROSTER("department.roster", true, "列出本公司一个具体部门按当前主归属的在职员工姓名和人数，参数为部门原称"),
    PERSON("employee.identity", true, "在有权查看的工作通讯录中按员工登记姓名或编号精确核实身份、部门或岗位。客户档案须另行查询"),
    MANAGER("department.manager", true, "查询本公司一个具体部门现任负责人，参数为部门原称"),
    LATEST_ACTIVITY("project.latest_activity", false, "按可见项目最近一次实际执行活动选择项目，与它同组核对其已确认的关联合同额。建档时间和签约时间是其他口径"),
    HIGHEST_CONTRACT("contract.highest_amount", false, "按公司合同台账的数值金额求最大，列出合同及其登记的签约单位或客户。与签约时间最近、某项目的金额分别查询"),
    LATEST_CONTRACT("contract.latest_signed", true, "从本公司登记台账选择签订日期最近的合同，可核对该合同的编号、签订日期、价格和利润核算依据；无需先提供合同名称。指定客户时 subject 使用客户姓名、单位名、简称或编号的原文。金额是该合同字段"),
    LINK_PROJECT("action.contract_project", false, "经办人明确要求为当前合同办理项目关联。只准备核对卡，由经办人选候选或按合同新建并确认。区别于查关联和操作说明"),
    LINKED_PROJECTS("contract.linked_projects", false, "从已明确的单份合同反查经确认关联的项目及其实际执行进度。输入可以是本轮合同引用、同轮先前读到的合同或上轮已核实的合同"),
    AMOUNT("project.contract_amount", true, "查询指定项目已关联合同的登记金额，参数为项目名称"),
    PROJECT("resource.project", true, "查询一个具体项目，或依据其真实资料分析、撰写内容"),
    CONTRACT("resource.contract", true, "查询一份具体合同，或依据其真实资料分析、撰写内容"),
    CUSTOMER("resource.customer", true, "查询一个具体客户，或依据其真实资料分析、撰写内容"),
    INTERVIEW("action.customer_interview", false, "明确要登记客户访谈，准备含联系人和待办的办理卡供核对"),
    NOTE("action.project_note", false, "明确要追加项目的阶段备注，准备办理卡供核对"),
    SCENE("scene.current", false, "仅专用合同录入或履约场景，围绕当前合同查询、分析或办理交还现有专用流程"),
    GENERAL("conversation.general", false, "通用知识、写作、翻译、复述或讨论假设，无需查询实际公司数据"),
    ACTION("conversation.action", false, "要求实际执行业务写入，当前目录无匹配的办理卡"),
    CLARIFY("conversation.clarify", false, "单项请求的目标、范围或指代有歧义，需要经办人补充；同一句内其他已明确的事项仍可分别交付"),
    UNSUPPORTED("conversation.unsupported", false, "请求的公司事实缺少可查接口，包括历史、统计维度和跨对象汇总");

    private final String id;
    private final boolean acceptsSubject;
    private final String description;
    Capability(String id, boolean acceptsSubject, String description) {
      this.id = id;
      this.acceptsSubject = acceptsSubject;
      this.description = description;
    }
    public String id() { return id; }
    public boolean acceptsSubject() { return acceptsSubject; }
    public String description() { return description; }
    public static Optional<Capability> find(String id) {
      return Arrays.stream(values()).filter(c -> c.id.equals(id)).findFirst();
    }
    public static String catalog() {
      return Arrays.stream(values()).filter(c -> c != REGISTERED).map(c -> c.id + " — " + c.description).collect(Collectors.joining("\n"));
    }
  }

  public record Mention(String kind, String literal) {}
  public enum TargetSource { SELF, CURRENT, PREVIOUS }
  public record Target(TargetSource source, String kind, String anchoredLiteral) {
    public Target(TargetSource source,String kind) { this(source,kind,""); }
    public static final java.util.Set<String> KINDS = java.util.Set.of("EMPLOYEE", "PROJECT", "CONTRACT", "CUSTOMER");
    public Target {
      if (source == null || kind == null || !KINDS.contains(kind) || source == TargetSource.SELF && !kind.equals("EMPLOYEE")) throw new Unavailable();
      if (anchoredLiteral==null || anchoredLiteral.length()>200 || anchoredLiteral.chars().anyMatch(Character::isISOControl))
        throw new Unavailable();
    }
  }
  public record Context(String previousCapability, String previousSubject, List<String> referenceKinds, List<Mention> mentions,
                        List<String> currentTargetKinds, List<String> previousTargetKinds, boolean awaitingInput) {
    public Context(String capability,String subject,List<String> kinds,List<Mention> mentions,
                   List<String> currentTargetKinds,List<String> previousTargetKinds) {
      this(capability,subject,kinds,mentions,currentTargetKinds,previousTargetKinds,false);
    }
    public Context(String capability,String subject,List<String> kinds,List<Mention> mentions) {
      this(capability,subject,kinds,mentions,List.of(),List.of());
    }
    public Context { referenceKinds = List.copyOf(referenceKinds); mentions = List.copyOf(mentions);
      currentTargetKinds=List.copyOf(currentTargetKinds); previousTargetKinds=List.copyOf(previousTargetKinds); }
    public Context(String capability, String subject, List<String> kinds) { this(capability, subject, kinds, List.of()); }
  }
  public enum Gap { OBJECT, FILTER, METRIC, SOURCE, RELATION, OPERATION }
  public enum BindingUse { SUBJECT_LITERAL, CONTRACT_SOURCE, CUSTOMER_OF_CONTRACT }
  public static boolean hasContractOutput(String capability) {
    return Capability.CONTRACT.id().equals(capability) || Capability.LATEST_CONTRACT.id().equals(capability)
        || Capability.HIGHEST_CONTRACT.id().equals(capability);
  }
  public enum RecordProjection {
    CUSTOMER_IDENTITY("仅取 CRM 登记身份原值，包括标准名称、客户编号、单位或个人类型、负责部门、个人所属单位"),
    RECORD_DETAILS("查已登记的其他资料，包括电话、联系人、访谈等具体记录，或身份与其他字段一起查"),
    ANALYSIS("依据客户资料分析、归纳、比较或拟写内容"),
    CURRENT_EMPLOYER("经原文确认查询当前员工所在单位的现有在职人员，无其他筛选");
    private final String description;
    RecordProjection(String description) { this.description=description; }
    public String description() { return description; }
    public boolean supports(Capability capability) {
      return this==CURRENT_EMPLOYER ? capability==Capability.COUNT || capability==Capability.ROSTER : capability==Capability.CUSTOMER;
    }
    public static String schema(Capability capability) {
      return Arrays.stream(values()).filter(v->v.supports(capability)).map(v->v.name()+"（"+v.description+"）").collect(Collectors.joining("、"));
    }
    public static Optional<RecordProjection> customerFields(List<String> fields) {
      var identity=List.of("NAME","NUMBER","TYPE","DEPARTMENT","COMPANY","CANONICAL_NAME","CUSTOMER_NUMBER","CUSTOMER_TYPE","OWNER_DEPARTMENT","AFFILIATED_COMPANY");
      var details=List.of("PHONE","EMAIL","CONTACT","INTERVIEW","FOLLOW_UP","RELATIONSHIPS","NOTES");
      if (fields.isEmpty() || fields.size()>12 || fields.stream().distinct().count()!=fields.size()
          || fields.stream().anyMatch(f->!identity.contains(f) && !details.contains(f))) return Optional.empty();
      return Optional.of(fields.stream().allMatch(identity::contains) ? CUSTOMER_IDENTITY : RECORD_DETAILS);
    }
  }
  /** A source coordinate, never a resource ID. Subject reuse always resolves in the destination domain. */
  public record Binding(BindingUse use,int sourceStep) {
    public Binding {
      if (use==null || sourceStep<0 || sourceStep>=MAX_STEPS || sourceStep==0 && use!=BindingUse.CONTRACT_SOURCE)
        throw new Unavailable();
    }
  }
  public enum ContractScope { COMPANY, CUSTOMER, PREVIOUS }
  /** Grounded selector arguments. The capability fixes the order, the workstation resolves the actual row and permissions. */
  public record ContractSelection(ContractScope scope, ContractRegisterQuestion query, String scopeText, String orderText) {
    public ContractSelection {
      if (scope == null || query == null || query.customer() != null || query.projects() || scopeText == null || orderText == null
          || scope == ContractScope.PREVIOUS && (!orderText.isEmpty() || !query.period().isEmpty())) throw new Unavailable();
    }
  }
  public record Diagnostic(Gap reason,String fragment,List<String> candidateIds,String inputKind) {
    public Diagnostic(Gap reason,String fragment,List<String> candidateIds) { this(reason,fragment,candidateIds,null); }
    public Diagnostic {
      if (reason == null || fragment == null || fragment.length() > 100 || fragment.chars().anyMatch(Character::isISOControl))
        throw new Unavailable();
      if (inputKind!=null && (reason!=Gap.OBJECT || !Target.KINDS.contains(inputKind))) throw new Unavailable();
      candidateIds=List.copyOf(candidateIds);
      if (candidateIds.size()>3 || candidateIds.stream().distinct().count()!=candidateIds.size()) throw new Unavailable();
    }
  }
  public record Step(String clause, String capability, String subject, ContractRegisterQuestion columns,
                     BusinessCapabilities.Definition definition,Diagnostic diagnostic,ContractSelection contractSelection,Binding binding,
                     RecordProjection recordProjection, Target target) {
    public Step(String clause,String capability,String subject,ContractRegisterQuestion columns,BusinessCapabilities.Definition definition,
                Diagnostic diagnostic,ContractSelection selection,Binding binding,RecordProjection projection) {
      this(clause,capability,subject,columns,definition,diagnostic,selection,binding,projection,null);
    }
    public Step(String clause,String capability,String subject,ContractRegisterQuestion columns,BusinessCapabilities.Definition definition,
                Diagnostic diagnostic,ContractSelection selection,Binding binding) { this(clause,capability,subject,columns,definition,diagnostic,selection,binding,null); }
    public Step(String clause,String capability,String subject,ContractRegisterQuestion columns,BusinessCapabilities.Definition definition,
                Diagnostic diagnostic,ContractSelection selection) { this(clause,capability,subject,columns,definition,diagnostic,selection,null); }
    public Step(String clause,String capability,String subject,ContractRegisterQuestion columns,BusinessCapabilities.Definition definition,
                Diagnostic diagnostic) { this(clause,capability,subject,columns,definition,diagnostic,null); }
    public Step(String clause,String capability,String subject,ContractRegisterQuestion columns,BusinessCapabilities.Definition definition) {
      this(clause,capability,subject,columns,definition,null);
    }
    public Step(String clause, String capability, String subject, ContractRegisterQuestion columns) { this(clause,capability,subject,columns,null); }
    public Step(String clause, String capability, String subject) { this(clause, capability, subject, null); }
    public Step {
      if (clause == null || clause.isBlank() || clause.length() > 1200 || Capability.BATCH.id().equals(capability))
        throw new Unavailable();
      if (diagnostic != null && !clause.contains(diagnostic.fragment())) throw new Unavailable();
      if (contractSelection != null && ((!clause.contains(contractSelection.scopeText())
          && !(binding!=null && binding.use()==BindingUse.SUBJECT_LITERAL && subject.equals(contractSelection.scopeText()))) || !clause.contains(contractSelection.orderText())))
        throw new Unavailable();
      new Decision(capability, subject, List.of(), columns,definition,diagnostic,contractSelection,binding,recordProjection,target);
    }
    public Decision decision() { return new Decision(capability,subject,List.of(),columns,definition,diagnostic,contractSelection,binding,recordProjection,target); }
  }
  public record Decision(String capability, String subject, List<Step> steps, ContractRegisterQuestion columns,
                         BusinessCapabilities.Definition definition,Diagnostic diagnostic,ContractSelection contractSelection,Binding binding,
                         RecordProjection recordProjection, Target target) {
    public Decision(String capability,String subject,List<Step> steps,ContractRegisterQuestion columns,BusinessCapabilities.Definition definition,
                    Diagnostic diagnostic,ContractSelection selection,Binding binding,RecordProjection projection) {
      this(capability,subject,steps,columns,definition,diagnostic,selection,binding,projection,null);
    }
    public Decision(String capability,String subject,List<Step> steps,ContractRegisterQuestion columns,BusinessCapabilities.Definition definition,
                    Diagnostic diagnostic,ContractSelection selection,Binding binding) { this(capability,subject,steps,columns,definition,diagnostic,selection,binding,null); }
    public Decision(String capability,String subject,List<Step> steps,ContractRegisterQuestion columns,BusinessCapabilities.Definition definition,
                    Diagnostic diagnostic,ContractSelection selection) { this(capability,subject,steps,columns,definition,diagnostic,selection,null); }
    public Decision(String capability,String subject,List<Step> steps,ContractRegisterQuestion columns,BusinessCapabilities.Definition definition,
                    Diagnostic diagnostic) { this(capability,subject,steps,columns,definition,diagnostic,null); }
    public Decision(String capability,String subject,List<Step> steps,ContractRegisterQuestion columns,BusinessCapabilities.Definition definition) {
      this(capability,subject,steps,columns,definition,null);
    }
    public Decision(String capability,String subject,List<Step> steps,ContractRegisterQuestion columns) { this(capability,subject,steps,columns,null); }
    public Decision(String capability, String subject, List<Step> steps) { this(capability, subject, steps, null); }
    public Decision(String capability, String subject) { this(capability, subject, List.of(), null); }
    public Decision {
      var type = definition == null ? Capability.find(capability).orElseThrow(Unavailable::new) : Capability.REGISTERED;
      if (target != null && (!"".equals(subject) || binding != null || contractSelection != null
          || type == Capability.REGISTERED && !definition.targetKinds().contains(target.kind()))) throw new Unavailable();
      if (diagnostic != null && type != Capability.CLARIFY && type != Capability.UNSUPPORTED) throw new Unavailable();
      if (type == Capability.REGISTERED && (definition == null || !definition.id().equals(capability)
          || Capability.find(capability).isPresent())) throw new Unavailable();
      if (columns != null && type != Capability.LATEST_CONTRACT) throw new Unavailable();
      if (recordProjection!=null && !recordProjection.supports(type)) throw new Unavailable();
      if (subject == null || subject.length() > 200 || subject.chars().anyMatch(Character::isISOControl)
          || (!(definition == null ? type.acceptsSubject : definition.acceptsSubject()) && !subject.isEmpty())) throw new Unavailable();
      subject = subject.strip();
      if (binding!=null && switch(binding.use()) {
        case SUBJECT_LITERAL -> subject.isEmpty() || !(definition==null ? type.acceptsSubject() : definition.mode()==BusinessCapabilities.Mode.READ && definition.acceptsSubject());
        case CUSTOMER_OF_CONTRACT -> type!=Capability.CUSTOMER || !subject.isEmpty();
        case CONTRACT_SOURCE -> type!=Capability.LINK_PROJECT && type!=Capability.LINKED_PROJECTS && (contractSelection==null || contractSelection.scope()!=ContractScope.PREVIOUS);
      }) throw new Unavailable();
      if (contractSelection != null && (type != Capability.LATEST_CONTRACT || !contractSelection.query().equals(columns)
          || contractSelection.scope() != ContractScope.CUSTOMER && !subject.isEmpty()
          || !contractSelection.scopeText().contains(subject))) throw new Unavailable();
      steps = List.copyOf(steps);
      if (type == Capability.BATCH ? steps.size() < 2 || steps.size() > MAX_STEPS : !steps.isEmpty()) throw new Unavailable();
      for (int i=0;i<steps.size();i++) {
        var source=steps.get(i).binding();
        if (source==null) continue;
        if (source.sourceStep()>i) throw new Unavailable();
        if (source.use()==BindingUse.CUSTOMER_OF_CONTRACT && !hasContractOutput(steps.get(source.sourceStep()-1).capability())) throw new Unavailable();
      }
    }
    Capability type() { return definition == null ? Capability.find(capability).orElseThrow() : Capability.REGISTERED; }
  }
  public static boolean covers(String prompt, List<Step> steps) { return TurnClauses.covers(prompt,steps); }
  public static boolean covers(String prompt, String clause) { return TurnClauses.covers(prompt,clause); }

  public record InferenceRequest(String modelId, String system, String user, int maxTokens) {}
  public enum ObjectSourceChoice { LITERAL, PREVIOUS, ASK }
  public record ObjectSourceReview(String prompt, String literal, String capability, String kind) {}
  @FunctionalInterface public interface Exchange {
    String complete(InferenceRequest request);
    default void requireReviewed() {}
    default boolean hasRemainingAttempt() { return true; }
    default boolean recordsAttempt(int attempt) { return true; }
    default java.util.UUID negotiationId() { return null; }
  }
  public static final class InferenceRequired extends RuntimeException {
    private final InferenceRequest request;
    public InferenceRequired(InferenceRequest request) { super(null, null, false, false); this.request = request; }
    public InferenceRequest request() { return request; }
  }
  public static final class InferenceChanged extends IllegalStateException {
    public InferenceChanged() { super("本轮意图依据或对话已变化，请重新发送。"); }
  }
  public interface Interpreter {
    Decision interpret(Actor actor, String prompt, Context context);
    default Decision interpret(Actor actor, String prompt, Context context, Exchange exchange) {
      throw new Unavailable(Failure.UNAVAILABLE);
    }
    default ObjectSourceChoice reviewObjectSource(Actor actor, ObjectSourceReview review, Exchange exchange) {
      return ObjectSourceChoice.LITERAL;
    }
  }
  public interface Resources { Summary lookup(Actor actor, String kind, String subject); }
  public enum Failure {
    DAILY_QUOTA("当前账号的当日模型额度不足。请次日重试，或联系管理员在「大模型配置」的「员工授权」中核对每日令牌额度。"),
    NOT_AUTHORIZED("当前账号未获授权使用公司的默认模型。请联系管理员，在「大模型配置」中为你的账号开通该模型的「员工授权」，再重新发送。"),
    NO_DEFAULT("公司工作站当前没有可用的默认模型。请联系管理员在「大模型配置」中启用模型，并在启用多个模型时设置全局默认。"),
    TIMEOUT("公司模型在时限内未完成意图分析。"),
    INTERRUPTED("本轮意图分析已中断。"),
    UNAVAILABLE("公司模型暂时不可用。"),
    INVALID_PLAN("公司模型未能生成可核对的办理计划。"),
    INVALID_CONTEXT("本轮输入或引用超出意图分析支持的范围。");
    private final String message;
    Failure(String message) { this.message=message; }
    public String publicMessage() { return message; }
  }
  public static class Unavailable extends RuntimeException {
    private final Failure reason;
    public Unavailable() { this(Failure.UNAVAILABLE); }
    public Unavailable(Failure reason) { super(reason.publicMessage()); this.reason=reason; }
    public Failure reason() { return reason; }
    public String publicMessage() { return reason.publicMessage(); }
  }
  public static final class InvalidProposal extends Unavailable {
    private final MissingObject missing;
    public InvalidProposal() { this(null); }
    public InvalidProposal(MissingObject missing) { super(Failure.INVALID_PLAN); this.missing=missing; }
    public MissingObject missing() { return missing; }
  }
  public record MissingObject(String kind,List<String> literals) {
    public MissingObject { literals=List.copyOf(literals); }
  }
  public static final class Clarify extends RuntimeException {
    public Clarify(String message) { super(message); }
  }
}
