package mailuo.workbench.platform.identity.application;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.Identity;
import mailuo.workbench.platform.identity.api.TaskAccess;
import mailuo.workbench.platform.identity.api.TaskAccessSource;

public final class EmployeeTaskAccess implements TaskAccess {
    private final Identity identity;
    private final Map<String, TaskAccessSource> domains;

    public EmployeeTaskAccess(Identity identity, List<TaskAccessSource> sources) {
        this.identity = Objects.requireNonNull(identity);
        this.domains = sources.stream().collect(
                Collectors.toUnmodifiableMap(source -> source.domain(), Function.identity()));
    }

    @Override
    public boolean permits(String sessionToken, Task task, Permission requested) {
        var employee = identity.currentActor(sessionToken);
        Objects.requireNonNull(requested);
        var source = domains.get(task.domain());
        if (source == null || !source.supportsTarget(task.id(), requested)) return false;
        return employee.hasPermission(Actor.ALL_TASKS) || source.permits(employee, task.id(), requested);
    }
}
