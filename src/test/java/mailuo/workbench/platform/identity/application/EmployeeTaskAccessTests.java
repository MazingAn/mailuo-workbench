package mailuo.workbench.platform.identity.application;

import java.util.List;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.InvalidSessionException;
import mailuo.workbench.platform.identity.api.TaskAccess.Permission;
import mailuo.workbench.platform.identity.api.TaskAccess.Task;
import mailuo.workbench.platform.identity.api.TaskAccessSource;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class EmployeeTaskAccessTests {
    private static final Task TASK = new Task("contracts", "review-1");
    private static final Permission READ = new Permission("read", "contract", "contract-1");
    private final EmployeeTaskAccess access = new EmployeeTaskAccess(token -> switch (token) {
        case "admin-session" -> new Actor("administrator", true);
        case "reviewer-session" -> new Actor("reviewer");
        case "other-session" -> new Actor("other");
        default -> throw new InvalidSessionException();
    }, List.of(new TaskAccessSource() {
        public String domain() { return TASK.domain(); }
        public boolean supportsTarget(String taskId, Permission requested) {
            return TASK.id().equals(taskId) && READ.equals(requested);
        }
        public boolean permits(Actor employee, String taskId, Permission requested) {
            return employee.employeeId().equals("reviewer");
        }
    }));

    @Test
    void administratorCanUseAValidTargetWithoutAnAssignment() {
        assertTrue(access.permits("admin-session", TASK, READ));
        assertFalse(access.permits("admin-session", new Task("unknown", TASK.id()), READ));
        assertFalse(access.permits("admin-session", new Task(TASK.domain(), "missing"), READ));
        assertFalse(access.permits("admin-session", TASK, new Permission("read", "contract", "foreign")));
        assertFalse(access.permits("admin-session", TASK, new Permission("read", "invoice", "contract-1")));
        assertFalse(access.permits("admin-session", TASK, new Permission("unknown", "contract", "contract-1")));
        assertThrows(NullPointerException.class, () -> access.permits("admin-session", TASK, null));
        assertThrows(IllegalArgumentException.class, () -> new Permission("read", "contract", " "));
    }

    @Test
    void employeeNeedsAccessToTheSpecificTaskAndResource() {
        assertTrue(access.permits("reviewer-session", TASK, READ));
        assertFalse(access.permits("other-session", TASK, READ));
        assertFalse(access.permits("reviewer-session", TASK, new Permission("read", "contract", "foreign")));
        assertThrows(InvalidSessionException.class, () -> access.permits("service-token", TASK, READ));
    }
}
