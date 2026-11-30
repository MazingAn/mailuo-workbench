package mailuo.workbench.platform.task.api;

/** 业务提醒的集成契约。办理者授权仍由发起领域核验。 */
public interface BusinessReminders {
  boolean reminderOpen(String taskId);
  boolean reminderDismissed(String taskId);
  boolean ownsTask(String taskId, String employeeId);
  void resolveBusinessReminder(String taskId);
  void ensureBusinessReminder(String taskId, String title, String employeeId, String organizationId);
}
