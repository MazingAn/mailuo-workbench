package mailuo.workbench.platform.identity.api;

/** 领域从自己的已确认任务、有效参与关系和对象归属判定此次操作。 */
public interface TaskAccessSource {
    String domain();

    /** 校验任务存在且允许此操作、资源类型和对象属于该任务的有效范围。不要求员工参与任务。 */
    boolean supportsTarget(String taskId, TaskAccess.Permission requested);

    /** 目标经校验后，依据该员工对任务及对象的授权判断。 */
    boolean permits(Actor employee, String taskId, TaskAccess.Permission requested);
}
