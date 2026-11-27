package mailuo.workbench.platform.evidence.api;

import java.util.Objects;

/** 修订保存的原件 ID、完整性信息和核对位置。具体位置格式由领域契约定义。 */
public record EvidenceReference(String evidenceId, OriginalBlob original, String locator) {
    public EvidenceReference {
        Objects.requireNonNull(original);
        if (evidenceId == null || evidenceId.isBlank() || locator == null || locator.isBlank()) {
            throw new IllegalArgumentException("Evidence ID and locator are required");
        }
    }
}
