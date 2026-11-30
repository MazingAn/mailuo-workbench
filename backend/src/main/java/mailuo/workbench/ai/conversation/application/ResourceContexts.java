package mailuo.workbench.ai.conversation.application;
import java.time.Clock;
import java.util.*;
import mailuo.workbench.ai.conversation.api.RecordField;
import mailuo.workbench.ai.conversation.api.ResourceContext.*;
import mailuo.workbench.ai.conversation.port.out.ResourceProvider;
import mailuo.workbench.platform.identity.api.*;
public final class ResourceContexts {
  private final Map<String,ResourceProvider> providers;private final Clock clock;
  public ResourceContexts(List<ResourceProvider> providers,Clock clock){this.clock=clock;var map=new LinkedHashMap<String,ResourceProvider>();for(var provider:providers){if(BusinessEvidence.KIND.equals(provider.kind())||map.put(provider.kind(),provider)!=null)throw new IllegalArgumentException("资源提供者重复");}this.providers=Map.copyOf(map);}

  public static Ref evidence(Summary summary) { return BusinessEvidence.reference(summary); }
  public static Ref primaryEvidence(Summary summary) { return BusinessEvidence.primaryReference(summary); }
  public static Ref fieldEvidence(Summary summary, RecordField field) { return BusinessEvidence.fieldReference(summary,field); }

  public record CustomerRelation(Ref customer, List<Ref> references) {}

  /** Resolve only the signing customer of the single contract attested by this result. */
  public Optional<CustomerRelation> relatedCustomer(Actor actor, List<Ref> sources) {
    if (sources == null || sources.isEmpty() || sources.size() > 50 || sources.stream().anyMatch(ref -> !validId(ref))) return Optional.empty();
    var proof = sources.stream().distinct().toList();
    var contracts = providers.get("CONTRACT");
    if (contracts == null) return Optional.empty();
    try {
      Optional<String> id;
      if (proof.size() == 1) {
        var stamp = proof.getFirst();
        var origin = BusinessEvidence.primaryOrigin(stamp).orElse(stamp);
        if ("CONTRACT".equals(origin.kind()) && !origin.equals(stamp) && !authorized(actor,proof).isEmpty()) id = Optional.of(origin.id());
        else {
          if (!Set.of(ContractRegisterQuestion.SOURCE,"CONTRACT_AMOUNT_RANK").contains(origin.kind())) return Optional.empty();
          var selector = providers.get(origin.kind());
          id = selector == null ? Optional.empty() : selector.selectedContract(actor,origin.id(),stamp);
        }
      } else {
        var roots = proof.stream().filter(ref -> "CONTRACT".equals(ref.kind())).toList();
        if (roots.size() != 1) return Optional.empty();
        var contract = roots.getFirst();
        if (!proof.stream().allMatch(ref -> ref.equals(contract) || BusinessEvidence.proves(ref,contract))
            || authorized(actor,proof).size() != proof.size()) return Optional.empty();
        id = Optional.of(contract.id());
      }
      return id.flatMap(contract -> contracts.signingCustomer(actor,contract)).map(link -> {
        var refs = new ArrayList<>(proof);
        refs.add(fieldEvidence(link.relation(),RecordField.SIGNING_CUSTOMER));
        return new CustomerRelation(link.customer(),List.copyOf(refs));
      });
    } catch (AgentConversations.Missing | AccessDenied unavailable) { return Optional.empty(); }
  }

  public Optional<Summary> field(Actor actor, Ref ref, RecordField field) {
    if (!validId(ref) || !field.kind().equals(ref.kind()) || !providers.containsKey(ref.kind()))
      throw new IllegalArgumentException("业务档案字段无效");
    return providers.get(ref.kind()).field(actor,ref.id(),field)
        .filter(value -> ref.equals(value.label().reference()) && value.dependencies().isEmpty() && value.text().length() <= 6000);
  }

  public Summary primary(Actor actor, Ref ref) {
    if (!validId(ref) || !providers.containsKey(ref.kind())) throw new IllegalArgumentException("业务档案引用无效");
    try {
      var record = providers.get(ref.kind()).primary(actor, ref.id());
      if (!ref.equals(record.label().reference())) throw new AgentConversations.Missing();
      return isolated(record);
    } catch (AccessDenied denied) { throw new AgentConversations.Missing(); }
  }

  static Summary isolated(Summary raw) {
    var clipped = bounded(raw);
    return new Summary(clipped.label(), clipped.text());
  }

  public Search exact(Actor actor, List<String> terms, String kind, int limit) {
    var kinds = List.of("PROJECT", "CONTRACT", "CUSTOMER");
    if (terms == null || terms.size() > 512 || limit < 1 || limit > 50 || kind != null && !kinds.contains(kind)
        || terms.stream().anyMatch(t -> t == null || t.isBlank() || t.length() > 200 || t.chars().anyMatch(Character::isISOControl)))
      throw new IllegalArgumentException("档案精确查询条件无效");
    var found = new LinkedHashMap<Ref, Label>();
    if (!terms.isEmpty()) for (String current : kind == null ? kinds : List.of(kind)) {
      var provider = providers.get(current);
      if (provider == null) continue;
      try {
        for (var label : provider.exact(actor, terms, limit + 1))
          if (current.equals(label.reference().kind())) found.putIfAbsent(label.reference(), label);
      } catch (AccessDenied denied) { /* The employee cannot read this domain. */ }
    }
    return new Search(found.values().stream().limit(limit).toList(), found.size() > limit, kinds);
  }

  public static boolean validId(Ref ref) {
    if (ref == null || ref.kind() == null || ref.kind().isBlank() || ref.kind().length() > 60
        || ref.id() == null || ref.id().isBlank() || ref.id().indexOf('\0') >= 0) return false;
    return ref.id().length() <= (BusinessEvidence.KIND.equals(ref.kind()) ? BusinessEvidence.MAX_ID_LENGTH : ContractRegisterQuestion.SOURCE.equals(ref.kind()) ? 650 : 256);
  }

  private ResourceProvider source(Ref ref, BusinessEvidence evidence) {
    if (!validId(ref)) return null;
    return BusinessEvidence.KIND.equals(ref.kind()) ? evidence : providers.get(ref.kind());
  }

  static Summary bounded(Summary raw) {
    if (raw.text().length() <= 6000) return raw;
    return new Summary(raw.label(), raw.text().substring(0, 6000) + "\n（摘要已节选，完整内容请打开来源核对）", raw.dependencies());
  }
  public Search search(Actor actor,String query,String kind,int limit){
    if(query==null||query.length()>200||limit<1||limit>50)throw new IllegalArgumentException("资源搜索条件无效");
    if(kind!=null&&!kind.isBlank()&&!providers.containsKey(kind))throw new IllegalArgumentException("资源类型无效");
    var labels=new ArrayList<Label>();
    for(var provider:providers.values())if(kind==null||kind.isBlank()||provider.kind().equals(kind)){
      try{labels.addAll(provider.search(actor,query.strip(),limit+1));}catch(AccessDenied unavailable){/* A module may be unavailable to this employee. */}
    }
    labels.sort(Comparator.comparing((Label label)->!label.title().equalsIgnoreCase(query.strip())).thenComparing(label->label.title().length()).thenComparing(Label::title));
    var distinct=new LinkedHashMap<Ref,Label>();labels.forEach(label->distinct.putIfAbsent(label.reference(),label));
    var items=new ArrayList<>(distinct.values());return new Search(items.stream().limit(limit).toList(),items.size()>limit,providers.keySet().stream().sorted().toList());
  }
  public Bundle resolve(Actor actor,List<Ref> refs){
    if(refs==null||refs.size()>50||refs.stream().anyMatch(Objects::isNull))throw new IllegalArgumentException("一次最多解析50个有效引用");
    var resources=new ArrayList<Summary>();var unavailable=new ArrayList<Ref>();int length=0;
    var evidence=new BusinessEvidence(providers);
    var queue=new ArrayDeque<>(refs);var visited=new HashSet<Ref>();
    while(!queue.isEmpty()){
      var ref=queue.removeFirst();if(!visited.add(ref))continue;
      if(visited.size()>50)throw new IllegalArgumentException("引用及关联来源过多，请缩小项目引用范围");
      var provider=source(ref,evidence);
      if(provider==null)throw new IllegalArgumentException("引用资源标识无效");
      try{var summary=bounded(provider.resolve(actor,ref.id()));length+=summary.text().length();if(length>65000)throw new IllegalArgumentException("引用上下文过大，请减少引用");resources.add(summary);queue.addAll(summary.dependencies());}
      catch(AccessDenied|AgentConversations.Missing missing){unavailable.add(ref);}
    }
    var visible=new HashSet<Ref>();
    resources.forEach(summary->visible.add(summary.label().reference()));
    var permitted=resources.stream().map(summary->new Summary(summary.label(),summary.text(),
        summary.dependencies().stream().filter(visible::contains).distinct().toList())).toList();
    return new Bundle(permitted,List.copyOf(unavailable),clock.instant());
  }
  public List<Ref> authorized(Actor actor,List<Ref> refs){
    if(refs==null||refs.size()>500)throw new IllegalArgumentException("一次最多核对500个引用");
    var result=new ArrayList<Ref>();var evidence=new BusinessEvidence(providers);
    for(var ref:refs.stream().distinct().toList()){
      var provider=source(ref,evidence);if(provider==null)continue;
      try{provider.authorize(actor,ref.id());result.add(ref);}catch(AccessDenied|AgentConversations.Missing unavailable){}
    }
    return List.copyOf(result);
  }
  public List<Label> labels(Actor actor,List<Ref> refs){
    if(refs==null||refs.size()>50)throw new IllegalArgumentException("一次最多读取50个资源标签");var result=new ArrayList<Label>();
    var evidence=new BusinessEvidence(providers);
    for(var ref:refs.stream().distinct().toList()){
      var provider=source(ref,evidence);if(provider==null)throw new IllegalArgumentException("引用资源标识无效");
      try{result.add(provider.describe(actor,ref.id()));}catch(AccessDenied|AgentConversations.Missing unavailable){}
    }
    return List.copyOf(result);
  }
}
