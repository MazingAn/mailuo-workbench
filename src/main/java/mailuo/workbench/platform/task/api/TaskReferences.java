package mailuo.workbench.platform.task.api;

import java.util.Set;
import mailuo.workbench.platform.identity.api.Actor;

/** 业务资料引用任务时，只返回当前员工仍可访问的编号。 */
@FunctionalInterface
public interface TaskReferences {
  Set<String> readableIds(Actor actor, Set<String> taskIds);

  final class Unavailable extends RuntimeException {}
}
