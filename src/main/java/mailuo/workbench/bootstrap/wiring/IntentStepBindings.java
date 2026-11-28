package mailuo.workbench.bootstrap.wiring;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import mailuo.workbench.ai.conversation.application.BusinessCapabilities;
import mailuo.workbench.ai.conversation.application.ContractRegisterQuestion;
import mailuo.workbench.ai.conversation.application.ContractProjectRequest;
import mailuo.workbench.ai.conversation.application.TurnIntent;
import mailuo.workbench.ai.conversation.application.TurnIntent.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** Resolves plan coordinates against prior validated leaves. No domain record or authorization is transferred here. */
final class IntentStepBindings {
  record Input(ObjectNode arguments, Binding binding) {}
  static final class Invalid extends RuntimeException {
    final String code;
    Invalid(String code) { this.code=code; }
  }
  private static final Set<String> SELECTION_KEYS=Set.of("scope","scopeText","order","orderText","periodText");

  /** Kept only for one proposal and its one correction; contains no resolved record or permission. */
  record VerifiedRead(JsonNode selector,String subject,JsonNode conditions,JsonNode projection) {
    static VerifiedRead from(ObjectNode node) {
      if (node.has("scope") && node.has("selection")) return null;
      var selector=node.has("scope") ? node.objectNode().set("scope",node.get("scope")) : node.get("selection");
      if (!(selector instanceof ObjectNode object) || !SELECTION_KEYS.containsAll(object.propertyNames())) return null;
      var normalized=object.deepCopy();
      String scope=normalized.path("scope").asString("").toUpperCase(java.util.Locale.ROOT);
      if (!Set.of("COMPANY","CUSTOMER").contains(scope)) return null;
      normalized.put("scope",scope);
      if (!normalized.has("order")) normalized.put("order","SIGNED_ON_DESC");
      for (String key:List.of("scopeText","orderText","periodText"))
        if (normalized.path(key).isString() && normalized.get(key).asString().isEmpty()) normalized.remove(key);
      if (node.has("subject") && !node.path("subject").isString()) return null;
      return new VerifiedRead(normalized,node.path("subject").asString(""),
          node.has("conditions") ? node.get("conditions") : node.arrayNode(),node.get("projection"));
    }

    boolean sameTarget(VerifiedRead echo) {
      return selector.equals(echo.selector) && subject.equals(echo.subject) && conditions.equals(echo.conditions);
    }
  }

  static Input prepare(JsonNode node,String clause,BusinessCapabilities.Definition definition,Context context,List<Step> earlier,
                       Map<Integer,VerifiedRead> verifiedReads) {
    if (!(node instanceof ObjectNode original)) throw new Invalid("invalid_fields");
    var args=original.deepCopy();
    for (String coordinate:List.of("sourceStep","subjectFrom","customerOfContractStep"))
      if (args.path(coordinate).isNull()) args.remove(coordinate);
    boolean latest=definition.id().equals(Capability.LATEST_CONTRACT.id());
    boolean link=definition.id().equals(Capability.LINK_PROJECT.id()) || definition.id().equals(Capability.LINKED_PROJECTS.id());
    if (!latest) {
      if (neutralProjection(args.get("projection"))) args.remove("projection");
      var selection=args.get("selection");
      if (selection!=null && (neutralText(selection) || selection.isObject() && selection.propertyNames().stream()
          .allMatch(key->SELECTION_KEYS.contains(key) && neutralText(selection.get(key))))) args.remove("selection");
      if (neutralText(args.get("scope"))) args.remove("scope");
    }
    if (definition.id().equals(Capability.HIGHEST_CONTRACT.id())) rankingArguments(args,clause);
    if (definition.id().equals(Capability.CUSTOMER.id())) {
      String coordinate=args.has("customerOfContractStep") ? "customerOfContractStep" : args.has("sourceStep") ? "sourceStep" : null;
      if (coordinate==null && args.has("subjectFrom") && neutralText(args.get("subject"))) {
        int index=source(args.get("subjectFrom"),earlier.size());
        if (contractResult(earlier.get(index-1))) {
          if (!sourceLiteral(earlier.get(index-1),context,"").isEmpty()) throw new Invalid("customer_source_ambiguous");
          coordinate="subjectFrom";
        }
      }
      if (coordinate!=null) {
        int index=source(args.remove(coordinate),earlier.size());
        if (!contractResult(earlier.get(index-1))) throw new Invalid("customer_source_kind");
        if (args.has("sourceStep") || args.has("subjectFrom") || !neutralText(args.get("subject")) ||
            context.mentions().stream().anyMatch(m->!m.literal().isEmpty() && clause.contains(m.literal())))
          throw new Invalid("customer_source_conflict");
        args.put("subject","");
        return new Input(args,new Binding(BindingUse.CUSTOMER_OF_CONTRACT,index));
      }
    }
    if (link) {
      var echo=VerifiedRead.from(args);
      if (echo!=null) {
        var matches=verifiedReads.entrySet().stream().filter(e->e.getValue().sameTarget(echo)).toList();
        if (matches.size()!=1) throw new Invalid(matches.size()>1 ? "contract_source_ambiguous":"contract_source_mismatch");
        var origin=matches.getFirst();
        int index=origin.getKey();
        if (!neutralProjection(echo.projection()) && !java.util.Objects.equals(origin.getValue().projection(),echo.projection()))
          throw new Invalid("contract_source_projection");
        if (args.has("sourceStep") && source(args.get("sourceStep"),earlier.size())!=index
            || args.has("subjectFrom") || context.mentions().stream().anyMatch(m->!m.literal().isEmpty() && clause.contains(m.literal())))
          throw new Invalid("contract_source_conflict");
        // An actual condition stated on the action still needs an executor that can enforce it.
        for (var condition:echo.conditions()) if (clause.contains(condition.asString())) throw new Invalid("contract_source_conflict");
        args.remove(List.of("selection","scope","projection","subject","conditions"));
        args.put("sourceStep",index);
      }
    }
    boolean previous=link && previousSelector(args,clause);
    String subject=args.path("subject").asString("");
    boolean pointer=link && !subject.isEmpty() && clause.contains(subject) && ContractProjectRequest.pointerLiteral(subject);
    if (link && !subject.isEmpty() && !pointer && (!clause.contains(subject) || context.mentions().stream()
        .noneMatch(m->m.kind().equals("CONTRACT") && m.literal().equals(subject)))) throw new Invalid("contract_source_conflict");
    if (args.has("sourceStep") || previous || pointer) {
      if (!link || args.has("subjectFrom") || args.has("subject") && !neutralText(args.get("subject"))
          && !pointer
          || args.has("conditions") && !(args.path("conditions").isArray() && args.path("conditions").isEmpty()))
        throw new Invalid("contract_source_conflict");
      int index;
      if (args.has("sourceStep")) {
        index=source(args.remove("sourceStep"),earlier.size());
        if (!contractStep(earlier.get(index-1))) throw new Invalid("contract_source_kind");
      } else {
        var sources=new ArrayList<Integer>();
        for (int i=0;i<earlier.size();i++) if (contractStep(earlier.get(i))) sources.add(i+1);
        if (sources.size()>1) throw new Invalid("contract_source_ambiguous");
        if (!sources.isEmpty()) index=sources.getFirst();
        else if (context.referenceKinds().contains(ContractRegisterQuestion.SOURCE) || context.referenceKinds().contains("CONTRACT")
            || Capability.LATEST_CONTRACT.id().equals(context.previousCapability()) || Capability.CONTRACT.id().equals(context.previousCapability())) index=0;
        else throw new Invalid("contract_source_missing");
      }
      args.put("subject","");
      return new Input(args,new Binding(BindingUse.CONTRACT_SOURCE,index));
    }
    String literal=args.path("subject").asString("");
    boolean explicit=args.has("subjectFrom");
    if (!explicit && (literal.isEmpty() || clause.contains(literal))) return new Input(args,null);
    if (!definition.acceptsSubject() || definition.mode()!=BusinessCapabilities.Mode.READ) {
      if (explicit) throw new Invalid("subject_binding_capability");
      return new Input(args,null);
    }
    if (args.has("subject") && !args.get("subject").isString()) throw new Invalid("subject_binding_literal");
    int index=0;
    if (explicit) {
      index=source(args.remove("subjectFrom"),earlier.size());
      String established=sourceLiteral(earlier.get(index-1),context,literal);
      if (established.isEmpty() || !literal.isEmpty() && !literal.equals(established)) throw new Invalid("subject_binding_conflict");
      literal=established;
    } else {
      for (int i=0;i<earlier.size();i++) if (literal.equals(sourceLiteral(earlier.get(i),context,literal))) {
        if (index!=0) throw new Invalid("subject_binding_ambiguous");
        index=i+1;
      }
      if (index==0) return new Input(args,null);
    }
    for (var mention:context.mentions()) if (!mention.literal().isBlank() && clause.contains(mention.literal())
        && !literal.equals(mention.literal())) throw new Invalid("subject_binding_conflict");
    args.put("subject",literal);
    return new Input(args,new Binding(BindingUse.SUBJECT_LITERAL,index));
  }

  private static int source(JsonNode value,int count) {
    if (value==null || !value.isIntegralNumber() || !value.canConvertToInt() || value.asInt()<1 || value.asInt()>count)
      throw new Invalid("source_step_range");
    return value.asInt();
  }
  private static String sourceLiteral(Step step,Context context,String requested) {
    var own=step.subject();
    if (!own.isEmpty() && step.clause().contains(own)) return own;
    var mentions=context.mentions().stream().map(Mention::literal).filter(s->!s.isBlank() && step.clause().contains(s))
        .filter(s->requested.isEmpty() || requested.equals(s)).distinct().toList();
    return mentions.size()==1 ? mentions.getFirst() : "";
  }
  private static boolean contractStep(Step step) {
    return step.capability().equals(Capability.LATEST_CONTRACT.id()) || step.capability().equals(Capability.CONTRACT.id());
  }
  private static boolean contractResult(Step step) {
    return TurnIntent.hasContractOutput(step.capability());
  }

  private static void rankingArguments(ObjectNode args,String clause) {
    if (args.has("selection") && SELECTION_KEYS.stream().anyMatch(args::has)) throw new Invalid("ranking_scope");
    var selector=args.has("selection") ? args.path("selection") : args;
    if (args.has("selection") && (!selector.isObject() || !SELECTION_KEYS.containsAll(selector.propertyNames())))
      throw new Invalid("ranking_selection");
    if (selector.has("scope") && !"COMPANY".equalsIgnoreCase(selector.path("scope").asString(""))) throw new Invalid("ranking_scope");
    if (selector.has("order") && !"AMOUNT_DESC".equalsIgnoreCase(selector.path("order").asString(""))) throw new Invalid("ranking_order");
    if (!selector.path("scopeText").asString("").isEmpty() || !selector.path("orderText").asString("").isEmpty())
      throw new Invalid("ranking_unbound_literal");
    for (String key:List.of("scopeText","orderText","periodText"))
      if (selector.has(key) && (!selector.get(key).isString() || !clause.contains(selector.get(key).asString())))
        throw new Invalid("ranking_literal");
    String period=selector.path("periodText").asString("");
    if (!period.isEmpty() && (!ContractRegisterQuestion.supportedRankingCondition(clause,period)
        || !java.util.stream.StreamSupport.stream(args.path("conditions").spliterator(),false)
            .anyMatch(c->c.isString() && c.asString().contains(period) && ContractRegisterQuestion.supportedRankingCondition(clause,c.asString()))))
      throw new Invalid("ranking_period");
    var fields=args.path("projection");
    if (args.has("projection")) {
      var allowed=Set.of("TITLE","NAME","CONTRACT","CONTRACT_NAME","CONTRACT_TITLE","NUMBER","CONTRACT_NUMBER","AMOUNT","PRICE","CURRENCY",
          "CUSTOMER","CUSTOMER_NAME","COUNTERPARTY","SIGNING_PARTY","合同名称","合同编号","合同金额","币种","签约方","签约客户","客户名称");
      if (!fields.isArray() || fields.size()>8) throw new Invalid("ranking_projection");
      for (var field:fields) if (!field.isString() || !allowed.contains(field.asString().toUpperCase(java.util.Locale.ROOT)))
        throw new Invalid("ranking_projection");
    }
    args.remove(List.of("scope","selection","order","scopeText","periodText","orderText","projection"));
  }
  private static boolean neutralText(JsonNode value) {
    return value==null || value.isNull() || value.isString() && value.asString().isEmpty();
  }
  private static boolean neutralProjection(JsonNode value) {
    return neutralText(value) || value.isArray() && value.isEmpty() || value.isObject() && value.propertyNames().stream()
        .allMatch(key->Set.of("price","profit").contains(key) && (neutralText(value.get(key))
            || value.get(key).isBoolean() && !value.get(key).asBoolean()));
  }
  private static boolean previousSelector(ObjectNode args,String clause) {
    var selector=args.get("selection");
    var scope=args.get("scope");
    if (selector==null && scope==null) return false;
    if (selector!=null) {
      if (scope!=null || !selector.isObject() || !SELECTION_KEYS.containsAll(selector.propertyNames())) throw new Invalid("selection_capability");
      scope=selector.get("scope");
      if (!neutralText(selector.get("order")) && !"VERIFIED_PREVIOUS".equals(selector.path("order").asString(""))
          || !neutralText(selector.get("periodText")) || !neutralText(selector.get("orderText"))
          || selector.has("scopeText") && (!selector.get("scopeText").isString() || !clause.contains(selector.get("scopeText").asString())))
        throw new Invalid("contract_source_conflict");
    }
    if (scope==null || !scope.isString() || !"PREVIOUS".equalsIgnoreCase(scope.asString())) throw new Invalid("selection_capability");
    args.remove("scope"); args.remove("selection");
    return true;
  }
}
