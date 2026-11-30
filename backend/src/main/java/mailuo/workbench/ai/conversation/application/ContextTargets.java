package mailuo.workbench.ai.conversation.application;

import java.util.LinkedHashSet;
import java.util.List;
import mailuo.workbench.ai.conversation.api.ResourceContext.Ref;
import mailuo.workbench.ai.conversation.domain.AgentConversation.Turn;
import mailuo.workbench.platform.identity.api.AccessDenied;
import mailuo.workbench.platform.identity.api.Actor;

/** Resolve a typed pointer from authorized sources. Text generated in the transcript never supplies an object ID. */
final class ContextTargets {
  record Bound(Ref entity, List<Ref> evidence) {}
  record Named(Bound bound, boolean exactMiss) {
    private static final Named MISSING = new Named(null,true);
    private static final Named UNRESOLVED = new Named(null,false);
  }
  private final ResourceContexts resources;
  private final DirectoryQuestion.Answers directory;
  ContextTargets(ResourceContexts resources, DirectoryQuestion.Answers directory) {
    this.resources = resources;
    this.directory = directory;
  }

  /** An exact user-supplied literal is resolved in the input domain declared by the operation. */
  Bound named(Actor actor, String kind, String literal) {
    return match(actor,kind,literal).bound();
  }

  Named match(Actor actor, String kind, String literal) {
    if (literal.isBlank() || literal.length() > 200 || literal.chars().anyMatch(Character::isISOControl)) return Named.UNRESOLVED;
    try {
      if ("EMPLOYEE".equals(kind)) {
        if (directory == null) return Named.UNRESOLVED;
        var result = directory.resolveQuestion(actor, DirectoryQuestion.person(literal));
        if (result.needsInput()) return Named.UNRESOLVED;
        if (result.exactMiss() && result.displayed().isEmpty()) return Named.MISSING;
        if (result.exactMiss() || result.displayed().size() != 1) return Named.UNRESOLVED;
        var person = result.displayed().getFirst();
        if (!literal.equals(person.name()) && !literal.equals(person.id())) return Named.UNRESOLVED;
        return new Named(new Bound(new Ref(kind, person.id()), List.of(result.summary().label().reference())),false);
      }
      var matches = resources.exact(actor, List.of(literal), kind, 1);
      if (matches.hasMore()) return Named.UNRESOLVED;
      if (matches.items().isEmpty()) return Named.MISSING;
      var root = matches.items().getFirst().reference();
      return new Named(new Bound(root, List.of(ResourceContexts.primaryEvidence(resources.primary(actor, root)))),false);
    } catch (AccessDenied | AgentConversations.Missing unavailable) {
      return Named.UNRESOLVED;
    }
  }

  static List<Ref> history(List<Turn> turns) {
    for (var turn : turns.reversed()) {
      if (turn.awaitingCapability() != null || turn.inputClosed() && turn.references().isEmpty()) return List.of();
      if (!turn.references().isEmpty()) return turn.references();
      // A workstation answer without evidence (e.g. an unresolved lookup) ends
      // the preceding subject. Only a generated conversational aside may skip it.
      if (turn.modelId() == null || turn.actionDraft() != null) return List.of();
    }
    return List.of();
  }

  List<String> available(Actor actor, List<Ref> refs, boolean current) {
    if (refs.isEmpty()) return List.of();
    var possible = new LinkedHashSet<String>();
    for (var ref : refs) {
      if (DirectoryQuestion.SOURCE.equals(ref.kind())) possible.add("EMPLOYEE");
      if (TurnIntent.Target.KINDS.contains(ref.kind())) possible.add(ref.kind());
      BusinessEvidence.primaryOrigin(ref).filter(r -> TurnIntent.Target.KINDS.contains(r.kind())).ifPresent(r -> possible.add(r.kind()));
    }
    var source = current ? TurnIntent.TargetSource.CURRENT : TurnIntent.TargetSource.PREVIOUS;
    return possible.stream().filter(kind -> resolve(actor,new TurnIntent.Target(source,kind),refs,refs) != null).toList();
  }

  Bound resolve(Actor actor, TurnIntent.Target target, List<Ref> explicit, List<Ref> previous) {
    try {
      if (target.source() == TurnIntent.TargetSource.SELF) {
        var result = directory.resolveQuestion(actor, new DirectoryQuestion(DirectoryQuestion.Kind.PERSON_ID, actor.employeeId()));
        if (result.displayed().size() != 1 || !result.displayed().getFirst().id().equals(actor.employeeId())) return null;
        return new Bound(new Ref("EMPLOYEE", actor.employeeId()), List.of(result.summary().label().reference()));
      }
      boolean current = target.source() == TurnIntent.TargetSource.CURRENT;
      var sources = current ? explicit : previous;
      if (sources.isEmpty() || sources.size() > 50 || !resources.authorized(actor,sources).containsAll(sources)) return null;
      var matches = new LinkedHashSet<Ref>();
      var proof = new LinkedHashSet<Ref>();
      if (target.kind().equals("EMPLOYEE")) {
        if (directory == null) return null;
        for (var source : sources) {
          if (current && source.kind().equals("EMPLOYEE")) {
            var result = directory.resolveQuestion(actor,new DirectoryQuestion(DirectoryQuestion.Kind.PERSON_ID,source.id()));
            if (result.displayed().size() != 1 || !source.id().equals(result.displayed().getFirst().id())) return null;
            matches.add(source);
            proof.add(result.summary().label().reference());
            continue;
          }
          if (!DirectoryQuestion.SOURCE.equals(source.kind())) continue;
          var query = DirectoryQuestion.fromSourceKey(source.id());
          if (query == null || query.kind() != DirectoryQuestion.Kind.PERSON && query.kind() != DirectoryQuestion.Kind.PERSON_ID) continue;
          var result = directory.resolveQuestion(actor,query);
          if (!source.equals(result.summary().label().reference()) || result.displayed().size() != 1 || result.needsInput() || result.exactMiss()) return null;
          matches.add(new Ref("EMPLOYEE", result.displayed().getFirst().id()));
          proof.add(source);
        }
      } else {
        for (var source : sources) {
          if (source.kind().equals(target.kind())) matches.add(source);
          BusinessEvidence.primaryOrigin(source).filter(ref -> ref.kind().equals(target.kind())).ifPresent(matches::add);
        }
        if (matches.size() != 1) return null;
        var root = matches.getFirst();
        sources.stream().filter(ref -> BusinessEvidence.proves(ref,root)).forEach(proof::add);
        if (current && proof.isEmpty()) proof.add(ResourceContexts.primaryEvidence(resources.primary(actor,root)));
        if (proof.isEmpty()) return null;
      }
      if (matches.size() != 1) return null;
      if (!target.anchoredLiteral().isEmpty()) {
        var named=match(actor,target.kind(),target.anchoredLiteral());
        if (named.bound()!=null) {
          if (!named.bound().entity().equals(matches.getFirst())) return null;
          proof.addAll(named.bound().evidence());
        } else if (!named.exactMiss()) return null;
      }
      if (!current && explicit.stream().anyMatch(r -> r.kind().equals(target.kind()) || target.kind().equals("EMPLOYEE") && r.kind().equals(DirectoryQuestion.SOURCE))) {
        var selection=resolve(actor,new TurnIntent.Target(TurnIntent.TargetSource.CURRENT,target.kind()),explicit,List.of());
        if (selection==null || !matches.getFirst().equals(selection.entity())) return null;
      }
      return new Bound(matches.getFirst(),List.copyOf(proof));
    } catch (AccessDenied | AgentConversations.Missing unavailable) {
      return null;
    }
  }
}
