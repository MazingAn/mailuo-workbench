package mailuo.workbench.bootstrap.wiring;

import java.util.List;
import java.util.Set;
import mailuo.workbench.ai.conversation.application.AgentConversations;
import mailuo.workbench.ai.conversation.api.ResourceContext.Label;
import mailuo.workbench.ai.conversation.api.ResourceContext.Summary;
import mailuo.workbench.ai.conversation.application.ResourceContexts;
import mailuo.workbench.ai.conversation.application.TurnIntent;
import mailuo.workbench.platform.identity.api.Actor;
import org.springframework.stereotype.Component;

@Component
final class TurnResourceLookup implements TurnIntent.Resources {
  private static final Set<String> KINDS = Set.of("PROJECT", "CONTRACT", "CUSTOMER");
  private final ResourceContexts resources;

  TurnResourceLookup(ResourceContexts resources) { this.resources = resources; }

  @Override public Summary lookup(Actor actor, String kind, String subject) {
    if (kind == null || !KINDS.contains(kind))
      throw new TurnIntent.Clarify("请说明要查哪个项目、合同或客户。");
    String hint = "PROJECT".equals(kind) ? "项目全名" : "完整名称或编号";
    String query = subject == null ? "" : subject.strip();
    if (query.isEmpty() || query.length() > 200 || query.chars().anyMatch(Character::isISOControl))
      throw new TurnIntent.Clarify("请提供" + hint + "。");

    var search = resources.exact(actor, List.of(query), kind, 50);
    if (search.hasMore())
      throw new TurnIntent.Clarify("匹配的档案较多，无法唯一确定。请在输入框引用具体档案。");
    var matches = search.items().stream().filter(label -> identifies(label, kind, query)).toList();
    if (matches.isEmpty()) throw unavailable(hint);
    if (matches.size() > 1)
      throw new TurnIntent.Clarify("多份档案匹配该名称或编号，请在输入框引用具体档案。");

    var ref = matches.getFirst().reference();
    try {
      var root = resources.primary(actor, ref);
      if (!identifies(root.label(), kind, query)) throw unavailable(hint);
      return root;
    } catch (AgentConversations.Missing missing) { throw unavailable(hint); }
  }

  private static TurnIntent.Clarify unavailable(String hint) {
    return new TurnIntent.Clarify("当前可见范围内未能核实这份档案，请核对" + hint + "，也可以在输入框引用具体档案。");
  }

  private static boolean identifies(Label label, String kind, String query) {
    if (!kind.equals(label.reference().kind())) return false;
    if (query.equalsIgnoreCase(label.title())) return true;
    // Project detail is a template name. Only customer and contract labels carry a business number here.
    return !kind.equals("PROJECT") && !query.equals("未填写") && query.equalsIgnoreCase(label.detail());
  }
}
