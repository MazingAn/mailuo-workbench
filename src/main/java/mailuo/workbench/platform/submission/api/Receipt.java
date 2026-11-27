package mailuo.workbench.platform.submission.api;

import java.time.Instant;
import java.util.Objects;

/** 一笔已确认提交的持久标识及服务器接受时间，重放时沿用原值。 */
public record Receipt(String receiptId, CommandMeta command, long version, Instant committedAt) {
    public Receipt {
        Objects.requireNonNull(command);
        Objects.requireNonNull(committedAt);
        if (receiptId == null || receiptId.isBlank()) {
            throw new IllegalArgumentException("Receipt ID is required");
        }
        if (version < 1 || version - 1 != command.expectedVersion()) {
            throw new IllegalArgumentException("Committed version must follow the expected version");
        }
    }
}
