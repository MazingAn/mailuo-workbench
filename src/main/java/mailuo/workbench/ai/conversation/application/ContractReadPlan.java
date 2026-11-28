package mailuo.workbench.ai.conversation.application;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import mailuo.workbench.ai.conversation.application.TurnIntent.*;

/** Combine adjacent field projections only when they address the same verified ledger selector. */
public final class ContractReadPlan {
  private ContractReadPlan() {}
  public record Span(int start,int end) {}
  public record Result(Decision decision,List<Integer> rawToNormalized,List<Span> spans) {}

  public static Result normalize(String prompt,Decision original,Context context) {
    var unchanged=new Result(original,List.of(),List.of());
    if (original.steps().size()<2 || !TurnIntent.covers(prompt,original.steps())) return unchanged;
    var steps=new ArrayList<Step>();
    var spans=new ArrayList<Span>();
    var coordinates=new ArrayList<Integer>();
    int offset=0;
    for (var raw:original.steps()) {
      int start=prompt.indexOf(raw.clause(),offset);
      offset=start+raw.clause().length();
      var step=remap(raw,coordinates);
      if (!steps.isEmpty() && sameSelection(steps.getLast(),step,context)) {
        int groupStart=spans.getLast().start();
        String clause=prompt.substring(groupStart,offset);
        var prior=steps.getLast();
        var query=prior.contractSelection().query();
        var fields=new ContractRegisterQuestion(query.price() || step.columns().price(),query.profit() || step.columns().profit(),query.period());
        if (clause.length()<=1200 && ContractRegisterQuestion.acceptsSemanticOrder(prior.contractSelection().orderText(),clause,prior.subject(),fields)) {
          var selector=new ContractSelection(prior.contractSelection().scope(),fields,prior.contractSelection().scopeText(),prior.contractSelection().orderText());
          steps.set(steps.size()-1,new Step(clause,prior.capability(),prior.subject(),fields,null,null,selector,prior.binding()));
          spans.set(spans.size()-1,new Span(groupStart,offset));
          coordinates.add(steps.size());
          continue;
        }
      }
      steps.add(step);
      spans.add(new Span(start,offset));
      coordinates.add(steps.size());
    }
    if (steps.size()==original.steps().size()) return unchanged;
    var effective=steps.size()==1 ? steps.getFirst().decision() : new Decision(Capability.BATCH.id(),"",steps);
    return new Result(effective,List.copyOf(coordinates),List.copyOf(spans));
  }

  private static Step remap(Step step,List<Integer> coordinates) {
    var source=step.binding();
    if (source==null || source.sourceStep()==0) return step;
    int index=coordinates.get(source.sourceStep()-1);
    if (index==source.sourceStep()) return step;
    return new Step(step.clause(),step.capability(),step.subject(),step.columns(),step.definition(),step.diagnostic(),
        step.contractSelection(),new Binding(source.use(),index),step.recordProjection());
  }

  private static boolean sameSelection(Step first,Step next,Context context) {
    var a=first.contractSelection();
    var b=next.contractSelection();
    if (a==null || b==null || a.scope()!=b.scope() || !a.scopeText().equals(b.scopeText()) || !a.query().period().equals(b.query().period())
        || !first.subject().equals(next.subject()) || !Objects.equals(first.binding(),next.binding())) return false;
    if (context.referenceKinds().stream().anyMatch(k->List.of("CUSTOMER","CONTRACT","PROJECT").contains(k))) return false;
    if (TurnObjectBinding.namesNewTarget(next.clause())) return false;
    if (a.scope()==ContractScope.PREVIOUS || a.scope()==ContractScope.CUSTOMER && (first.subject().isEmpty()
        || ContractRegisterQuestion.customerRole(first.clause())!=ContractRegisterQuestion.customerRole(next.clause()))) return false;
    for (var mention:context.mentions()) if (!mention.literal().isEmpty()
        && (first.clause().contains(mention.literal()) || next.clause().contains(mention.literal()))
        && !(a.scope()==ContractScope.CUSTOMER && mention.kind().equals("CUSTOMER") && first.subject().equals(mention.literal()))) return false;
    return ContractRegisterQuestion.acceptsSemanticOrder(a.orderText(),first.clause(),first.subject(),a.query())
        && ContractRegisterQuestion.acceptsSemanticOrder(b.orderText(),next.clause(),next.subject(),b.query());
  }
}
