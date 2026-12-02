package mailuo.workbench.business.projects.domain;

import static mailuo.workbench.business.projects.api.ProjectGovernance.Status.*;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.*;
import mailuo.workbench.business.projects.api.ProjectGovernance.*;

public final class GovernanceRules {
  private GovernanceRules() {}

  private static final Map<Kind,List<List<Status>>> PATHS = Map.of(
      Kind.RISK, List.of(List.of(OPEN, IN_PROGRESS, RESOLVED, CLOSED)),
      Kind.ISSUE, List.of(List.of(OPEN, IN_PROGRESS, RESOLVED, CLOSED)),
      Kind.CHANGE, List.of(List.of(PROPOSED, IN_REVIEW, APPROVED, IMPLEMENTED), List.of(IN_REVIEW, REJECTED)),
      Kind.DELIVERABLE, List.of(List.of(DRAFT, SUBMITTED, ACCEPTED), List.of(SUBMITTED, RETURNED, DRAFT)),
      Kind.REVIEW, List.of(List.of(PENDING, IN_REVIEW, PASSED), List.of(IN_REVIEW, RETURNED, IN_REVIEW)),
      Kind.COMMUNICATION, List.of(List.of(PLANNED, RECORDED, CLOSED)),
      Kind.TASK, List.of(List.of(TODO, IN_PROGRESS, DONE), List.of(IN_PROGRESS, BLOCKED, IN_PROGRESS)));

  public static String identifier(String id, String label) {
    if (id == null || !id.matches("[a-zA-Z0-9_-]{1,128}")) throw new IllegalArgumentException(label + "无效");
    return id;
  }

  private static String text(String value, int max, boolean required, String label) {
    if (value == null || value.isBlank()) {
      if (required) throw new IllegalArgumentException("请填写" + label);
      return null;
    }
    value = value.strip();
    if (value.length() > max || value.indexOf(0) >= 0) throw new IllegalArgumentException(label + "过长或包含无效字符");
    return value;
  }

  public static Edit normalize(Edit e) {
    if (e == null || e.version() == null || e.version() < 0 || e.kind() == null || e.status() == null)
      throw new IllegalArgumentException("请提供治理事项类型、状态和当前版本");
    String date = text(e.dueOn(), 10, false, "截止日期");
    if (date != null) {
      try { if (!LocalDate.parse(date).toString().equals(date)) throw new DateTimeException("date"); }
      catch (DateTimeException invalid) { throw new IllegalArgumentException("截止日期须为有效的 YYYY-MM-DD 日期"); }
    }
    if (e.materialRequired() && e.kind() != Kind.DELIVERABLE) throw new IllegalArgumentException("仅交付物可要求归档材料");
    var materials = new LinkedHashSet<String>();
    if (e.materialIds() != null) for (String id : e.materialIds()) materials.add(identifier(id, "归档资料编号"));
    if (materials.size() > 50) throw new IllegalArgumentException("一项最多引用50份归档资料");
    return new Edit(e.version(), identifier(e.requestId(), "办理请求号"), e.kind(), text(e.title(), 200, true, "事项名称"),
        text(e.description(), 4000, false, "说明"), e.status(), text(e.ownerId(), 160, true, "负责人"),
        date, text(e.stageId(), 80, false, "关联阶段"), List.copyOf(materials), e.materialRequired(), text(e.note(), 3000, false, "办理备注"));
  }

  public static void transition(Edit previous, Edit next) {
    var paths = PATHS.get(next.kind());
    if (previous == null) {
      if (next.status() != paths.getFirst().getFirst()) throw new IllegalArgumentException("新建事项须从初始状态开始");
      return;
    }
    if (previous.kind() != next.kind()) throw new IllegalArgumentException("已有事项不能更改类型");
    if (next.materialRequired() && next.status() == ACCEPTED && next.materialIds().isEmpty())
      throw new IllegalArgumentException("该交付物要求归档，请关联资料后再验收");
    if (previous.status() == next.status()) return;
    if (next.note() == null) throw new IllegalArgumentException("请填写本次状态变更的办理备注");
    for (var path : paths) {
      for (int i = 1; i < path.size(); i++) if (path.get(i-1) == previous.status() && path.get(i) == next.status()) return;
    }
    throw new IllegalArgumentException("该事项不能直接流转到所选状态");
  }
}
