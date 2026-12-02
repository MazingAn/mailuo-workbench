package mailuo.workbench.bootstrap.wiring;

import java.util.ArrayList;
import java.util.List;
import mailuo.workbench.ai.conversation.api.ResourceContext.*;
import mailuo.workbench.ai.conversation.application.AgentConversations;
import mailuo.workbench.ai.conversation.application.BusinessCapabilities;
import mailuo.workbench.ai.conversation.application.BusinessCapabilities.*;
import mailuo.workbench.ai.conversation.application.ResourceContexts;
import mailuo.workbench.ai.conversation.port.out.ResourceProvider;
import mailuo.workbench.platform.identity.api.Actor;

/** A list answer and its evidence use exactly the same employee-scoped query, including empty results. */
final class EmployeeListCapability implements BusinessCapabilities.Module, ResourceProvider {
  static final int LIMIT = 8;
  record Row(String id, String text) {}
  record Page(List<Row> rows, boolean more) {}
  interface Query { Page read(Actor actor, String keyword); }

  private final Definition definition;
  private final String kind;
  private final String title;
  private final boolean keyword;
  private final Query query;

  EmployeeListCapability(String id, String domain, String description, String kind, String title, boolean keyword,
      List<String> resultFields, Query query, String... directNames) {
    this.definition = new Definition(id, domain, description, keyword,
        keyword ? List.of("可选 subject，使用原文中的单一检索词") : List.of(), List.of(), Mode.READ,
        List.of(directNames), List.of(), resultFields);
    this.kind = kind;
    this.title = title;
    this.keyword = keyword;
    this.query = query;
  }

  @Override public List<Registration> registrations() { return List.of(new Registration(definition, this::execute)); }
  @Override public String kind() { return kind; }
  @Override public List<Label> search(Actor actor, String text, int limit) { return List.of(); }

  private Result execute(Request request) {
    var term = request.subject().strip();
    if (!term.isEmpty() && !request.inheritedLiteral() && !request.clause().contains(term))
      return Result.issue(Status.NEEDS_INPUT, "请提供本次要检索的原词。");
    var summary = resolve(request.actor(), term.isEmpty() ? "list" : "q/" + term);
    return Result.read(summary.text(), List.of(ResourceContexts.primaryEvidence(summary)));
  }

  @Override public Summary resolve(Actor actor, String id) {
    String term = "";
    if (!"list".equals(id)) {
      if (!keyword || id == null || !id.startsWith("q/") || id.length() > 202) throw new AgentConversations.Missing();
      term = id.substring(2);
      if (term.isBlank() || !term.equals(term.strip()) || term.chars().anyMatch(Character::isISOControl))
        throw new AgentConversations.Missing();
    }
    var page = query.read(actor, term);
    var identities = new ArrayList<String>();
    identities.add(actor.employeeId());
    var text = new StringBuilder(title);
    if (!term.isEmpty()) text.append("（检索词「").append(term).append("」）");
    if (page.rows().isEmpty()) text.append("。当前可见范围内没有匹配记录。");
    else {
      for (var row : page.rows()) {
        identities.add(row.id());
        String line = row.text().replaceAll("[\\p{Cntrl}\\s]+", " ").strip();
        if (line.codePointCount(0, line.length()) > 300) line = line.substring(0, line.offsetByCodePoints(0, 299)) + "…";
        text.append("\n- ").append(line);
      }
      if (page.more()) text.append("\n仅显示前 ").append(page.rows().size()).append(" 条，可到工作台查看其余记录。");
    }
    identities.add(text.toString());
    return new Summary(new Label(new Ref(kind, id), title, "当前员工可见范围", List.of(title),
        AmountEvidenceVersion.of(identities)), text.toString());
  }
}
