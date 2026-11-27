package mailuo.workbench.platform.audit.api;

import java.time.Instant;
import java.util.UUID;

public record OperationEvent(
    UUID id,
    String actorId,
    Instant occurredAt,
    Instant completedAt,
    String method,
    String action,
    String objectId,
    Integer result,
    String beforeData,
    String afterData,
    String requestData,
    String clientAddress,
    String outcome) {}
