package mailuo.workbench.business.workrecords.application;

import java.time.*;
import java.time.temporal.TemporalAdjusters;
import java.util.*;
import mailuo.workbench.business.workrecords.api.WorkRecords.*;
import mailuo.workbench.business.workrecords.port.out.*;
import mailuo.workbench.platform.identity.api.Actor;

public final class PersonalWorkRecords {
  private final PersonalRecordsStore store;
  private final WorkRecordProjects projects;
  public PersonalWorkRecords(PersonalRecordsStore store, WorkRecordProjects projects) {
    this.store = store;
    this.projects = projects;
  }
  private static LocalDate monday(LocalDate day) {
    if (day == null || day.getYear() < 1900 || day.getYear() > 9998) throw new IllegalArgumentException("工作日期无效");
    return day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
  }
  public Week week(Actor actor, LocalDate day) {
    var start = monday(day);
    var end = start.plusDays(6);
    var entries = store.weekAndObjectives(actor.employeeId(), start, end);
    var hours = new ArrayList<Entry>();
    var growth = new ArrayList<Entry>();
    var objectives = new ArrayList<Entry>();
    Entry report = null;
    for (var entry : entries) switch (entry.kind()) {
      case HOURS -> hours.add(entry);
      case GROWTH -> growth.add(entry);
      case OBJECTIVE -> objectives.add(entry);
      case REPORT -> report = entry;
    }
    return new Week(start, end, List.copyOf(hours), List.copyOf(growth), List.copyOf(objectives), report);
  }
  public Draft draft(Actor actor, LocalDate day) {
    var week = week(actor, day);
    var body = new StringBuilder(week.start() + " 至 " + week.end() + "\n\n本周工作\n");
    if (week.hours().isEmpty()) body.append("尚无工时记录\n");
    for (var entry : week.hours()) body.append(entry.day()).append("  ").append(entry.title())
        .append("（").append(entry.minutes()).append(" 分钟）").append(entry.body().isEmpty() ? "" : " " + entry.body()).append('\n');
    body.append("\n成长与收获\n");
    if (week.growth().isEmpty()) body.append("尚无成长记录\n");
    for (var entry : week.growth()) body.append(entry.day()).append("  ").append(entry.title())
        .append(entry.body().isEmpty() ? "" : " " + entry.body()).append('\n');
    return new Draft(body.toString().stripTrailing());
  }
  public Entry save(Actor actor, String id, Input input) {
    if (input == null || input.kind() == null || input.version() < 0 || input.version() == Long.MAX_VALUE)
      throw new IllegalArgumentException("工作记录类型或版本无效");
    var start = monday(input.day());
    boolean report = input.kind() == Kind.REPORT;
    if (report ? !("week-" + start).equals(id) : id == null || !id.matches("[a-f0-9-]{36}"))
      throw new IllegalArgumentException("工作记录编号无效");
    String title = report ? "个人周报" : text(input.title(), 180, true);
    String body = text(input.body(), report ? 64000 : 2500, report);
    Integer minutes = null;
    String project = null;
    List<KeyResult> results = List.of();
    if (input.kind() == Kind.HOURS) {
      minutes = input.minutes();
      if (minutes == null || minutes < 1 || minutes > 1440) throw new IllegalArgumentException("工时应为 1 至 1440 分钟");
      project = input.projectId();
      if (project != null && (project.isBlank() || project.length() > 128 || !projects.participates(actor,project)))
        throw new IllegalArgumentException("只能关联本人当前参与的项目");
    }
    if (input.kind() == Kind.OBJECTIVE) {
      if (input.results() == null || input.results().isEmpty() || input.results().size() > 20)
        throw new IllegalArgumentException("每个目标需要 1 至 20 个关键结果");
      results = input.results().stream().map(result -> {
        if (result == null || result.progress() < 0 || result.progress() > 100)
          throw new IllegalArgumentException("关键结果进度应为 0 至 100");
        return new KeyResult(text(result.title(), 180, true), result.progress());
      }).toList();
    }
    var next = new Entry(id, input.version()+1, input.kind(), report ? start : input.day(), title, body, minutes, project, results);
    var current = store.find(actor.employeeId(), id);
    if (current.filter(next::equals).isPresent()) return next;
    if (current.map(Entry::version).orElse(0L) != input.version() || current.filter(row -> row.kind() != input.kind()).isPresent())
      throw conflict();
    if (store.save(actor.employeeId(), next, input.version())) return next;
    return store.find(actor.employeeId(), id).filter(next::equals).orElseThrow(PersonalWorkRecords::conflict);
  }
  private static IllegalStateException conflict() { return new IllegalStateException("工作记录已更新，请刷新核对"); }
  private static String text(String value, int max, boolean required) {
    String text = value == null ? "" : value.strip();
    if (text.length() > max || text.indexOf('\0') >= 0 || required && text.isBlank()) throw new IllegalArgumentException("记录内容为空或过长");
    return text;
  }
}
