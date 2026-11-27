package mailuo.workbench.ai.conversation.application;
import java.time.Clock;
import java.util.*;
import mailuo.workbench.ai.conversation.api.ResourceContext.*;
import mailuo.workbench.ai.conversation.port.out.ResourceProvider;
import mailuo.workbench.platform.identity.api.*;
public final class ResourceContexts {
  private final Map<String,ResourceProvider> providers;private final Clock clock;
  public ResourceContexts(List<ResourceProvider> providers,Clock clock){this.clock=clock;var map=new LinkedHashMap<String,ResourceProvider>();for(var provider:providers){if(map.put(provider.kind(),provider)!=null)throw new IllegalArgumentException("资源提供者重复");}this.providers=Map.copyOf(map);}
  private Ref checked(Ref ref){if(ref==null||ref.kind()==null||!providers.containsKey(ref.kind())||ref.id()==null||ref.id().isBlank()||ref.id().length()>256||ref.id().indexOf('\0')>=0)throw new IllegalArgumentException("引用资源标识无效");return ref;}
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
    var queue=new ArrayDeque<>(refs);var visited=new HashSet<Ref>();
    while(!queue.isEmpty()){
      var ref=queue.removeFirst();if(!visited.add(ref))continue;
      if(visited.size()>50)throw new IllegalArgumentException("引用及关联来源过多，请缩小项目引用范围");
      checked(ref);
      try{var raw=providers.get(ref.kind()).resolve(actor,ref.id());var text=raw.text();if(text.length()>6000)text=text.substring(0,6000)+"\n（摘要已节选，完整内容请打开来源核对）";var summary=new Summary(raw.label(),text,raw.dependencies());length+=summary.text().length();if(length>65000)throw new IllegalArgumentException("引用上下文过大，请减少引用");resources.add(summary);queue.addAll(summary.dependencies());}
      catch(AccessDenied|AgentConversations.Missing missing){unavailable.add(ref);}
    }
    return new Bundle(List.copyOf(resources),List.copyOf(unavailable),clock.instant());
  }
  public List<Ref> authorized(Actor actor,List<Ref> refs){
    if(refs==null||refs.size()>500)throw new IllegalArgumentException("一次最多核对500个引用");
    var result=new ArrayList<Ref>();
    for(var ref:refs.stream().distinct().toList()){
      if(ref==null||ref.kind()==null||!providers.containsKey(ref.kind())||ref.id()==null||ref.id().length()>256)continue;
      try{providers.get(ref.kind()).authorize(actor,ref.id());result.add(ref);}catch(AccessDenied|AgentConversations.Missing unavailable){}
    }
    return List.copyOf(result);
  }
  public List<Label> labels(Actor actor,List<Ref> refs){
    if(refs==null||refs.size()>50)throw new IllegalArgumentException("一次最多读取50个资源标签");var result=new ArrayList<Label>();
    for(var ref:refs.stream().distinct().toList()){checked(ref);try{result.add(providers.get(ref.kind()).describe(actor,ref.id()));}catch(AccessDenied|AgentConversations.Missing unavailable){}}
    return List.copyOf(result);
  }
}
