package mailuo.workbench.ai.conversation.application;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;
import mailuo.workbench.ai.conversation.api.ResourceContext.Ref;
import mailuo.workbench.ai.conversation.domain.ActionDraft;
import mailuo.workbench.platform.identity.api.AccessDenied;
import mailuo.workbench.platform.identity.api.Actor;

/** Employee-facing plans describe authorized operations. Ownership of data, permissions and writes stays in each domain. */
public final class BusinessCapabilities {
  public enum Mode { READ, CONFIRM, CONTROL }
  public enum Status { DONE, NEEDS_INPUT, UNSUPPORTED, DENIED, UNAVAILABLE, AWAITING_CONFIRMATION }
  private static final Pattern ID = Pattern.compile("[a-z][a-z0-9_]*(?:\\.[a-z][a-z0-9_]*){1,4}");
  public record Definition(String id, String domain, String description, boolean acceptsSubject, List<String> parameters,
                           List<String> referenceKinds, Mode mode, List<String> directNames, List<String> targetKinds,
                           List<String> resultFields) {
    public Definition(String id,String domain,String description,boolean acceptsSubject,List<String> parameters,
                      List<String> referenceKinds,Mode mode,List<String> directNames,List<String> targetKinds) {
      this(id,domain,description,acceptsSubject,parameters,referenceKinds,mode,directNames,targetKinds,List.of());
    }
    public boolean takesOneNamedObject() { return mode == Mode.READ && acceptsSubject && targetKinds.size() == 1; }
    public Definition(String id,String domain,String description,boolean acceptsSubject,List<String> parameters,
                      List<String> referenceKinds,Mode mode,List<String> directNames) {
      this(id,domain,description,acceptsSubject,parameters,referenceKinds,mode,directNames,List.of());
    }
    public Definition(String id,String domain,String description,boolean acceptsSubject,List<String> parameters,
                      List<String> referenceKinds,Mode mode) {
      this(id,domain,description,acceptsSubject,parameters,referenceKinds,mode,List.of());
    }
    public Definition {
      if (id == null || id.length() > 80 || !ID.matcher(id).matches() || domain == null || domain.isBlank()
          || description == null || description.isBlank()) throw new IllegalArgumentException("业务能力元数据不完整");
      parameters = List.copyOf(parameters); referenceKinds = List.copyOf(referenceKinds); directNames = List.copyOf(directNames);
      targetKinds = List.copyOf(targetKinds);
      resultFields = List.copyOf(resultFields);
      if (!TurnIntent.Target.KINDS.containsAll(targetKinds)) throw new IllegalArgumentException("上下文对象类型无效");
      Objects.requireNonNull(mode);
      if (!directNames.isEmpty() && (mode != Mode.READ || acceptsSubject || !referenceKinds.isEmpty()
          || directNames.stream().anyMatch(String::isBlank))) throw new IllegalArgumentException("直达名称仅用于无参数的只读菜单");
    }
  }
  public record Request(Actor actor, String clause, String subject, List<Ref> references, boolean inheritedLiteral, Ref target) {
    public Request(Actor actor,String clause,String subject,List<Ref> references,boolean inheritedLiteral) {
      this(actor,clause,subject,references,inheritedLiteral,null);
    }
    public Request(Actor actor,String clause,String subject,List<Ref> references) { this(actor,clause,subject,references,false); }
    public Request { Objects.requireNonNull(actor); Objects.requireNonNull(clause); Objects.requireNonNull(subject); references=List.copyOf(references); }
  }
  public record Result(Status status, String text, List<Ref> references, ActionDraft draft) {
    public Result(String text,List<Ref> references,ActionDraft draft) {
      this(draft == null ? Status.DONE : Status.AWAITING_CONFIRMATION,text,references,draft);
    }
    public Result {
      Objects.requireNonNull(status); references=List.copyOf(references);
      if (text == null || text.isBlank() || (status == Status.AWAITING_CONFIRMATION) != (draft != null))
        throw new IllegalArgumentException("业务能力结果与确认状态不一致");
      if (draft != null) draft.checkSources(references);
    }
    public static Result read(String text,List<Ref> references) { return new Result(Status.DONE,text,references,null); }
    public static Result issue(Status status,String text) {
      if (status == Status.DONE || status == Status.AWAITING_CONFIRMATION) throw new IllegalArgumentException("请提供业务结果或确认草稿");
      return new Result(status,text,List.of(),null);
    }
  }
  @FunctionalInterface public interface Handler { Result prepare(Request request); }
  public record Registration(Definition definition, Handler handler) {
    public Registration { Objects.requireNonNull(definition); Objects.requireNonNull(handler); }
    public Result prepare(Request request) {
      if (request.target() != null && (!definition.targetKinds().contains(request.target().kind()) || !request.subject().isEmpty())
          || !definition.acceptsSubject() && !request.subject().isEmpty()
          || request.references().stream().anyMatch(ref -> !definition.referenceKinds().contains(ref.kind())))
        return Result.issue(Status.NEEDS_INPUT,"当前操作无法使用这些输入，请核对对象与引用范围。");
      try {
        var result = Objects.requireNonNull(handler.prepare(request));
        if (result.draft() != null && definition.mode() != Mode.CONFIRM)
          throw new IllegalStateException("只读能力不能生成办理草稿");
        if (definition.mode() == Mode.CONFIRM && result.status() == Status.DONE)
          throw new IllegalStateException("待确认办理不能作为已完成写入返回");
        return result;
      } catch (AccessDenied hidden) {
        return Result.issue(Status.DENIED,"当前账号无权执行这项操作。");
      } catch (AgentConversations.Missing hidden) {
        return Result.issue(Status.UNAVAILABLE,"对应资料当前不可用。");
      }
    }
  }
  @FunctionalInterface public interface Module { List<Registration> registrations(); }
  public record Candidates(List<Definition> definitions, boolean expanded, int detailedCount) {
    public Candidates(List<Definition> definitions,boolean expanded) { this(definitions,expanded,definitions.size()); }
    public Candidates {
      definitions=List.copyOf(definitions);
      if (detailedCount<0 || detailedCount>definitions.size()) throw new IllegalArgumentException("能力目录分段无效");
    }
    public Optional<Definition> find(String id) { return definitions.stream().filter(d -> d.id().equals(id)).findFirst(); }
  }

  private final Map<String,Registration> operations;
  private final Map<String,Definition> definitions;
  private record SearchEntry(Definition definition,Set<String> terms,Set<String> fields) {}
  private final List<SearchEntry> searchIndex;

  public BusinessCapabilities(List<Module> modules) {
    var all = new LinkedHashMap<String,Definition>();
    for (var capability : TurnIntent.Capability.values()) {
      if (capability == TurnIntent.Capability.BATCH || capability == TurnIntent.Capability.REGISTERED) continue;
      all.put(capability.id(),builtin(capability));
    }
    var registered = new HashMap<String,Registration>();
    for (var module : modules) for (var entry : module.registrations()) {
      var d = entry.definition();
      if (d.mode() == Mode.CONTROL || TurnIntent.Capability.find(d.id()).isPresent() || all.putIfAbsent(d.id(),d) != null)
        throw new IllegalArgumentException("重复或保留的业务能力标识：" + d.id());
      registered.put(d.id(),entry);
    }
    operations=Map.copyOf(registered); definitions=Map.copyOf(all);
    searchIndex = all.values().stream().map(d -> {
      var fields = tokens(String.join(" ",d.parameters())+" "+String.join(" ",d.directNames()));
      var terms = tokens(d.domain()+" "+d.description());
      terms.addAll(fields);
      return new SearchEntry(d,Set.copyOf(terms),Set.copyOf(fields));
    }).toList();
  }
  public static BusinessCapabilities defaults() { return new BusinessCapabilities(List.of()); }
  public Optional<Registration> find(String id) { return Optional.ofNullable(operations.get(id)); }
  public Candidates all() {
    return new Candidates(definitions.values().stream().sorted(Comparator.comparing(Definition::id)).toList(),true);
  }

  private static Definition builtin(TurnIntent.Capability cap) {
    String domain = switch (cap) {
      case COUNT, ROSTER, DEPT_COUNT, DEPT_ROSTER, PERSON, MANAGER -> "组织人事";
      case LATEST_ACTIVITY, AMOUNT, PROJECT, NOTE -> "项目";
      case HIGHEST_CONTRACT, LATEST_CONTRACT, LINK_PROJECT, LINKED_PROJECTS, CONTRACT -> "合同";
      case CUSTOMER, INTERVIEW -> "客户";
      default -> "对话";
    };
    Mode mode = switch (cap) {
      case INTERVIEW, NOTE, LINK_PROJECT -> Mode.CONFIRM;
      case GENERAL, SCENE, ACTION, CLARIFY, UNSUPPORTED -> Mode.CONTROL;
      default -> Mode.READ;
    };
    List<String> refs = switch (cap) {
      case PROJECT, AMOUNT, NOTE, LATEST_ACTIVITY -> List.of("PROJECT");
      case CONTRACT, LINKED_PROJECTS, LINK_PROJECT, HIGHEST_CONTRACT -> List.of("CONTRACT");
      case LATEST_CONTRACT, CUSTOMER, INTERVIEW -> List.of("CUSTOMER");
      case SCENE -> List.of("CONTRACT_INTAKE","CONTRACT_FOLLOW_UP");
      default -> List.of();
    };
    List<String> params = switch (cap) {
      case DEPT_COUNT, DEPT_ROSTER, MANAGER -> List.of("部门原名");
      case PERSON -> List.of("员工登记姓名或编号");
      case LATEST_CONTRACT -> List.of("客户姓名或单位","签订年份或年月","价格","利润核算依据");
      case HIGHEST_CONTRACT -> List.of("登记签订年份或年月","合同金额","签约客户");
      case LATEST_ACTIVITY -> List.of("项目执行实绩","已确认合同额");
      case NOTE -> List.of("项目","阶段","备注原文");
      case INTERVIEW -> List.of("访谈对象","联系人","访谈记录","待办内容及截止时间");
      case LINK_PROJECT -> List.of("已有合同","选择已有项目或根据合同建项","待确认关联");
      case PROJECT, AMOUNT -> List.of("项目名称");
      case CONTRACT -> List.of("合同名称"); case CUSTOMER -> List.of("客户名称","登记身份","档案字段","资料分析","合同签约方来源");
      default -> List.of();
    };
    var targets = switch (cap) {
      case PERSON -> List.of("EMPLOYEE");
      case PROJECT, CONTRACT, CUSTOMER -> refs;
      default -> List.<String>of();
    };
    List<String> resultFields = switch (cap) {
      case COUNT -> List.of("本公司可见在职员工人数");
      case ROSTER -> List.of("本公司可见在职员工人数","在职员工姓名");
      case DEPT_COUNT -> List.of("部门名称","部门在职员工人数");
      case DEPT_ROSTER -> List.of("部门名称","部门在职员工人数","在职员工姓名");
      case PERSON -> List.of("员工姓名","员工编号","主归属部门","当前岗位");
      case MANAGER -> List.of("部门名称","部门负责人姓名");
      case PROJECT -> List.of("项目名称","阶段状态","阶段计划日期","阶段实际日期");
      case LATEST_ACTIVITY -> List.of("项目名称","执行阶段名称","阶段状态","最近实绩更新时间");
      case AMOUNT -> List.of("项目名称","合同编号","合同登记金额","合同币种","合同登记版本");
      case CONTRACT -> List.of("合同名称");
      case LATEST_CONTRACT -> List.of("合同名称","合同编号","合同签订日期");
      case HIGHEST_CONTRACT -> List.of("合同名称","合同编号","合同登记金额","合同币种");
      case LINKED_PROJECTS -> List.of("项目名称");
      case CUSTOMER -> List.of("客户标准名称","客户编号","客户类型","客户管理部门");
      default -> List.of();
    };
    return new Definition(cap.id(),domain,cap.description(),cap.acceptsSubject(),params,refs,mode,List.of(),targets,resultFields);
  }

  private static final Pattern OPEN = Pattern.compile("^(?:(?:请|帮我|请帮我)?(?:打开|看看|看一下|查看|查一下|进入|显示))");
  private static final String LIST_QUESTION = "(?:哪些|什么|哪几项|哪几条)";
  private static final Pattern OWN_LIST = Pattern.compile("(?:请问)?(?:我(?:现在|目前|当前)?(?:都|还)?有" + LIST_QUESTION
      + "(?<topic>.+?)|(?<name>我的.+?)(?:都|还)?有" + LIST_QUESTION + ")(?:呢|吗)?");
  private static String menuText(String text) {
    return Normalizer.normalize(text,Normalizer.Form.NFKC).strip().replaceFirst("[。.!！?？]+$","").strip();
  }
  public Optional<Registration> direct(String question) {
    if (question == null || question.length() > 120) return Optional.empty();
    String original = menuText(question);
    String name = OPEN.matcher(original).replaceFirst("").strip();
    var list = OWN_LIST.matcher(name);
    String listName = list.matches() ? (list.group("name") != null ? list.group("name") : "我的" + list.group("topic")) : "";
    var matches = operations.values().stream().filter(r -> r.definition().directNames().stream()
        .map(BusinessCapabilities::menuText).anyMatch(alias -> alias.equals(original) || alias.equals(name) || alias.equals(listName))).limit(2).toList();
    return matches.size() == 1 ? Optional.of(matches.getFirst()) : Optional.empty();
  }

  // Retrieve capability descriptions, never business rows. The model selects the actual plan from this candidate list.
  private static final Pattern WORD = Pattern.compile("[\\p{IsHan}]+|[a-z0-9_]+");
  private static final Pattern SEGMENTS = Pattern.compile("[，,。;；!?！？]+");
  private static Set<String> tokens(String text) {
    var result = new HashSet<String>();
    var matcher = WORD.matcher(Normalizer.normalize(text,Normalizer.Form.NFKC).toLowerCase(Locale.ROOT));
    while (matcher.find()) {
      var word = matcher.group();
      var cps = word.codePoints().toArray();
      if (Character.UnicodeScript.of(cps[0]) != Character.UnicodeScript.HAN) result.add(word);
      else for (int i=1;i<cps.length;i++) result.add(new String(cps,i-1,2));
    }
    return result;
  }
  public Candidates retrieve(String prompt, TurnIntent.Context context) {
    var words = tokens(prompt);
    var kinds = new HashSet<>(context.referenceKinds());
    context.mentions().forEach(m -> kinds.add(m.kind()));
    record Match(Definition definition, int terms, int score) {}
    var scored = new ArrayList<Match>();
    for (var entry : searchIndex) {
      var d = entry.definition();
      int terms = (int) words.stream().filter(entry.terms()::contains).count();
      int fields = (int) words.stream().filter(entry.fields()::contains).count();
      int score = terms + 2 * fields + (kinds.stream().anyMatch(d.referenceKinds()::contains) ? 3 : 0)
          + (d.id().equals(context.previousCapability()) ? 2 : 0);
      scored.add(new Match(d,terms,score));
    }
    scored.sort(Comparator.comparingInt(Match::score).reversed().thenComparing(m -> m.definition().id()));
    var domains = new HashSet<String>();
    for (var hit : scored) if (hit.terms() >= 2 || hit.terms() > 0 && hit.score() >= 3) domains.add(hit.definition().domain());
    boolean expanded = domains.isEmpty() || scored.stream().noneMatch(m -> m.terms() >= 3)
        || SEGMENTS.splitAsStream(prompt).map(BusinessCapabilities::tokens).filter(t -> t.size() >= 2)
            .anyMatch(t -> searchIndex.stream().noneMatch(entry -> !Collections.disjoint(t,entry.terms())));
    var candidates = scored.stream().filter(m -> expanded || m.definition().mode() == Mode.CONTROL
        || domains.contains(m.definition().domain()) || m.terms() > 0 || m.score() > 0).map(Match::definition).toList();
    return new Candidates(candidates,expanded);
  }
  /** Rank detailed schemas by context; every other registered operation remains selectable by its purpose. */
  public Candidates planningCandidates(String prompt,TurnIntent.Context context) {
    var ranked=retrieve(prompt,context);
    if (ranked.expanded()) return ranked;
    var included=ranked.definitions().stream().map(Definition::id).collect(java.util.stream.Collectors.toSet());
    var offered=new ArrayList<>(ranked.definitions());
    all().definitions().stream().filter(d->!included.contains(d.id())).forEach(offered::add);
    return new Candidates(offered,true,ranked.definitions().size());
  }

  /** Check a missing-operation claim against the full executable catalog, independent of wording. */
  public Candidates availabilityReview() {
    var allowed=all().definitions().stream().filter(d->d.mode()!=Mode.CONTROL
        || d.id().equals(TurnIntent.Capability.UNSUPPORTED.id()) || d.id().equals(TurnIntent.Capability.CLARIFY.id())).toList();
    return new Candidates(allowed,true);
  }
}
