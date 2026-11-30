package mailuo.workbench.platform.audit.api;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import mailuo.workbench.platform.identity.api.Actor;

/** 对象审计的只读契约，由能读取权威修订或可重建投影的实现提供。 */
@FunctionalInterface
public interface Audit {
    /** 每页均须核验当前员工的审计能力和对象可见性。空游标从首页开始。 */
    Page list(Actor reader, String resourceType, String resourceId, Optional<String> cursor, int limit);

    record Page(List<SubmissionAuditFact> facts, Optional<String> nextCursor) {
        public Page {
            facts = List.copyOf(facts);
            Objects.requireNonNull(nextCursor);
        }
    }
}
