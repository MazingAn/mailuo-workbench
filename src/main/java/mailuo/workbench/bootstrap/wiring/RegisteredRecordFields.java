package mailuo.workbench.bootstrap.wiring;

import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import mailuo.workbench.ai.conversation.api.RecordField;
import mailuo.workbench.ai.conversation.api.ResourceContext.*;
import mailuo.workbench.business.contracts.api.ContractIntake;
import mailuo.workbench.business.projects.api.ProjectExecution;

final class RegisteredRecordFields {
  private RegisteredRecordFields() {}

  static Optional<Summary> project(String id, String name, ProjectExecution.View view, RecordField field) {
    String value;
    if (field == RecordField.PROGRESS) value = "登记完成率为 " + view.progress() + "%。";
    else if (field == RecordField.BLOCKED_STEPS || field == RecordField.BLOCKED_NOTES) {
      var blocked = view.plan().steps().stream().filter(s -> s.state() == ProjectExecution.StepState.BLOCKED).toList();
      if (blocked.isEmpty()) value = "当前没有标记为阻塞的工序。";
      else if (field == RecordField.BLOCKED_STEPS)
        value = "当前阻塞工序为" + blocked.stream().map(ProjectExecution.Step::title).collect(Collectors.joining("、")) + "。";
      else value = "当前阻塞工序及登记说明\n" + blocked.stream().map(step -> step.title() + "：" +
          (step.note() == null || step.note().isBlank() ? "未登记说明" : step.note())).collect(Collectors.joining("\n"));
    } else return Optional.empty();
    return summary(id,name,field,"项目执行计划",value);
  }

  private static final Pattern ADVANCE = Pattern.compile("预付款|预付金");
  private static final Pattern FIRST = Pattern.compile("首付款|首款|首期款|第一期款");
  private static final Pattern FINAL = Pattern.compile("尾款|末期款|最后一期款");
  private static final Pattern MULTIPLE = Pattern.compile("分(?:[两二三四五六七八九十\\d]+|多)期");

  static Summary linkedProjects(Label contract, List<ProjectExecution.ContractProgressFact> visible) {
    var text = new StringBuilder("合同《").append(contract.title()).append("》（").append(contract.detail()).append("）。");
    var identities = new StringBuilder();
    ContractRegisterAnswerSource.appendProjects(visible, contract.reference().id(), text, identities);
    // Identically named projects can have the same visible progress. Bind the receipt to their actual identities too.
    long version = Long.parseUnsignedLong(ContractRegisterAnswerSource.digest(identities.toString()).substring(0, 16), 16) >>> 1;
    var label = new Label(contract.reference(), contract.title(), "已确认关联项目与执行进度", List.of("合同", "项目"), version);
    if (text.length() > 6000) {
      text.setLength(Math.max(0, text.lastIndexOf("\n- ", 5900)));
      text.append("\n其余项目进度较长，请打开对应项目核对执行计划。");
    }
    return new Summary(label, text.toString());
  }

  static Optional<Summary> contract(String id, String title, ContractIntake.Details intake, RecordField field) {
    if (intake == null || intake.payments() == null) return Optional.empty();
    Pattern wanted = switch (field) {
      case PAYMENT -> null;
      case ADVANCE_PAYMENT -> ADVANCE;
      case FIRST_PAYMENT -> FIRST;
      case FINAL_PAYMENT -> FINAL;
      default -> throw new IllegalArgumentException("合同付款字段无效");
    };
    var matching = intake.payments().stream()
        .filter(clause -> wanted == null || wanted.matcher(clause.text()).find()).toList();
    if (matching.size() != 1) return Optional.empty();
    var clause = matching.getFirst();
    long phases = List.of(ADVANCE,FIRST,FINAL).stream().filter(p -> p.matcher(clause.text()).find()).count();
    if (phases > 1 || MULTIPLE.matcher(clause.text()).find()) return Optional.empty();
    String value = "登记付款条款为“" + clause.text() + "”";
    if (clause.due() != null) value += "，登记期限为“" + clause.due() + "”";
    return summary(id,title,field,clause.text(),value + "。");
  }

  private static Optional<Summary> summary(String id, String title, RecordField field, String detail, String value) {
    var label = new Label(new Ref(field.kind(),id),title,detail,List.of(),1);
    String body = "「" + title + "」" + value;
    return body.length() <= 6000 ? Optional.of(new Summary(label,body)) : Optional.empty();
  }
}
