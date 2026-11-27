package mailuo.workbench.ai.enterpriseagent.api;

import java.time.Instant;
import java.util.Objects;
import java.util.Set;

/** 调用方按审核主体读权裁剪的一次操作。授权引用指向操作当时的判定或快照。 */
public record AuditObservation(String eventId, String taskId, String actorId, String action,
                               ResourceVersion resource, String authorizationRef,
                               Instant occurredAt, Outcome outcome, Set<String> evidenceRefs) {
    public enum Outcome { ALLOWED, DENIED }

    public record ResourceVersion(String resourceType, String resourceId, long version) {
        public ResourceVersion {
            required(resourceType, "资源类型");
            required(resourceId, "资源标识");
            if (version < 1) throw new IllegalArgumentException("资源版本须为正数");
        }
    }

    public AuditObservation {
        required(eventId, "事件标识");
        required(taskId, "任务标识");
        required(actorId, "主体标识");
        required(action, "操作");
        Objects.requireNonNull(resource, "缺少资源版本");
        required(authorizationRef, "当时授权的引用");
        Objects.requireNonNull(occurredAt, "缺少操作时间");
        Objects.requireNonNull(outcome, "缺少操作结果");
        evidenceRefs = Set.copyOf(evidenceRefs);
        evidenceRefs.forEach(ref -> required(ref, "证据引用"));
    }

    public boolean containsReference(String ref) {
        return eventId.equals(ref) || authorizationRef.equals(ref) || evidenceRefs.contains(ref);
    }

    static void required(String value, String label) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException("缺少" + label);
    }
}
