package mailuo.workbench.ai.enterpriseagent.api;

import java.util.List;
import java.util.Set;

/** 可替换的只读审核插件。调用参数只含已授权的观察与引用。 */
public interface SecurityReviewPlugin {
    String id();
    List<Finding> review(AuditObservation observation);

    record Finding(String eventId, String description, Set<String> basisRefs) {
        public Finding {
            AuditObservation.required(eventId, "事件标识");
            AuditObservation.required(description, "发现说明");
            basisRefs = Set.copyOf(basisRefs);
            if (basisRefs.isEmpty()) throw new IllegalArgumentException("审核发现须引用判断依据");
            basisRefs.forEach(ref -> AuditObservation.required(ref, "依据引用"));
        }
    }
}
