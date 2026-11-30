package mailuo.workbench.ai.conversation.application;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import mailuo.workbench.ai.conversation.api.ResourceContext.Ref;
import mailuo.workbench.ai.conversation.application.DirectoryQuestion.EmployeeOption;
import mailuo.workbench.ai.conversation.application.DirectoryQuestion.Resolution;
import mailuo.workbench.ai.conversation.application.FinalizeTurn.Verified;
import mailuo.workbench.ai.conversation.domain.AgentConversation.Turn;
import mailuo.workbench.platform.identity.api.AccessDenied;
import mailuo.workbench.platform.identity.api.Actor;

/** The first receipt describes the original name lookup. Subsequent receipts identify the offered phonetic matches. */
record EmployeeSelection(String precedingTurnId, List<Ref> receipts, String number, boolean cancelled) {
  private static final Pattern CANCEL = Pattern.compile("(?:算了|取消(?:查询|选择|确认)?|不(?:用|要|再)?查了|不用了|换个话题)");
  private static final Pattern SLOT_WORD = Pattern.compile("员工编号|员工号|工号|编号|号码|名字|姓名|员工|同事|刚才|查一下|查询|核对|确认|选择|那个|那位|这位|指|说|我|想|要|查|选|就|是|的|为|[\\s，,:：]+");
  private static final Pattern ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_.-]{0,199}");

  static boolean active(Turn turn) {
    return turn != null && TurnIntent.Capability.PERSON.id().equals(turn.awaitingCapability())
        && !turn.references().isEmpty() && turn.references().stream().allMatch(ref -> person(ref) != null);
  }

  // Older workstations sometimes delegated a reply to a general model. Reuse the last verified request
  // only across a contiguous sequence of unsourced slot replies, never across a completed business read.
  static Turn recover(List<Turn> turns) {
    if (turns.isEmpty()) return null;
    var last = turns.getLast();
    int i = turns.size() - 1;
    while (i > 0 && ungrounded(turns.get(i))) i--;
    var anchor = turns.get(i);
    if (anchor == last || !active(anchor)) return last;
    var original = person(anchor.references().getFirst()).subject();
    var candidateIds = anchor.references().stream().skip(1).map(ref -> person(ref).subject()).toList();
    for (int j = i + 1; j < turns.size(); j++) {
      var prompt = turns.get(j).prompt();
      var continuation = reply(anchor, prompt);
      if (continuation == null || continuation.cancelled()) return last;
      if (continuation.number() == null ? !prompt.contains(original) : !candidateIds.contains(continuation.number())) return last;
    }
    return new Turn(last.id(), null, last.prompt(), last.response(), last.modelId(), last.createdAt(),
        anchor.references(), null, anchor.awaitingCapability());
  }

  private static boolean ungrounded(Turn turn) {
    return !turn.inputClosed() && (turn.awaitingCapability() == null || TurnIntent.Capability.PERSON.id().equals(turn.awaitingCapability()))
        && turn.sopId() == null && turn.actionDraft() == null
        && turn.references().isEmpty() && turn.parts().isEmpty();
  }

  /** Consume a reply to the open number field. A separate task or another named object goes through normal routing. */
  static EmployeeSelection reply(Turn turn, String prompt) {
    String text = trimReply(prompt);
    if (text.isEmpty() || text.length() > 600) return null;
    var receipts = turn.references();
    if (CANCEL.matcher(text).matches()) return new EmployeeSelection(turn.id(), receipts, null, true);
    String original = person(receipts.getFirst()).subject();
    if (!text.equals(original) && (ID.matcher(text).matches()
        || receipts.stream().skip(1).anyMatch(r -> text.equals(person(r).subject()))))
      return new EmployeeSelection(turn.id(), receipts, text, false);
    var slot = SLOT_WORD.matcher(text);
    var id = ID.matcher(text);
    String number = null;
    for (int pos = 0; pos < text.length();) {
      if (text.startsWith(original, pos)) { pos += original.length(); continue; }
      if (slot.region(pos, text.length()).lookingAt()) { pos = slot.end(); continue; }
      if (number == null && id.region(pos, text.length()).lookingAt()) {
        number = id.group();
        pos = id.end();
        continue;
      }
      return null;
    }
    return new EmployeeSelection(turn.id(), receipts, number, false);
  }

  private static String trimReply(String prompt) { return prompt.strip().replaceFirst("[。.!！?？]+$", "").strip(); }

  private static DirectoryQuestion person(Ref ref) {
    if (ref == null || !DirectoryQuestion.SOURCE.equals(ref.kind())) return null;
    var query = DirectoryQuestion.fromSourceKey(ref.id());
    return query != null && query.kind() == DirectoryQuestion.Kind.PERSON ? query : null;
  }

  private static Verified stale() {
    return new Verified("上轮员工候选的通讯录依据已变化，请重新提供要查的员工姓名或编号。", List.of(), "UNAVAILABLE");
  }

  private static Resolution current(Actor actor, DirectoryQuestion.Answers directory, Ref receipt) {
    var result = directory.resolveQuestion(actor, person(receipt));
    return result.summary().label().reference().equals(receipt) ? result : null;
  }

  static List<EmployeeOption> offered(Actor actor, DirectoryQuestion.Answers directory, List<Ref> receipts) {
    try {
      var original = current(actor, directory, receipts.getFirst());
      if (original == null) return List.of();
      if (original.needsInput() && receipts.size() == 1) return original.displayed();
      if (!original.exactMiss() || receipts.size() < 2) return List.of();
      var offered = new ArrayList<EmployeeOption>();
      for (var receipt : receipts.subList(1, receipts.size())) {
        var option = current(actor, directory, receipt);
        if (option == null || option.displayed().size() != 1) return List.of();
        var employee = option.displayed().getFirst();
        if (!employee.id().equals(person(receipt).subject())) return List.of();
        offered.add(employee);
      }
      return List.copyOf(offered);
    } catch (AccessDenied | AgentConversations.Missing denied) {
      return List.of();
    }
  }

  Verified verify(Actor actor, DirectoryQuestion.Answers directory) {
    if (cancelled) return new Verified("已取消这次员工核对。", List.of(), "DONE");
    var offered = offered(actor, directory, receipts);
    if (offered.isEmpty()) return stale();
    try {
      for (var employee : offered) {
        if (employee.id().equals(number)) {
          var query = new DirectoryQuestion.EmployeeHint(person(receipts.getFirst()).subject(), number, employee.name());
          return directory.checkedEmployee(actor, query)
              .map(summary -> new Verified(summary.text(), List.of(summary.label().reference())))
              .orElseGet(EmployeeSelection::stale);
        }
      }
      var options = offered.stream().map(EmployeeOption::description).toList();
      return new Verified("请回复要核对的员工编号。上轮候选：" + String.join("、", options) + "。", receipts, "NEEDS_INPUT");
    } catch (AccessDenied | AgentConversations.Missing denied) {
      return stale();
    }
  }
}
