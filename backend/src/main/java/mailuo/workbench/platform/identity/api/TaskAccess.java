package mailuo.workbench.platform.identity.api;

import java.util.Objects;

/** 员工用当前工作站会话办理一项具体任务时的对象级授权。 */
public interface TaskAccess {
    record Task(String domain, String id) {
        public Task {
            requireText(domain);
            requireText(id);
        }
    }

    record Permission(String action, String resourceType, String resourceId) {
        public Permission {
            requireText(action);
            requireText(resourceType);
            requireText(resourceId);
        }
    }

    boolean permits(String sessionToken, Task task, Permission requested);

    private static void requireText(String value) {
        if (Objects.requireNonNull(value).isBlank()) {
            throw new IllegalArgumentException("Task and resource identifiers must contain text");
        }
    }
}
