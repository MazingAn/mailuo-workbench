package mailuo.workbench.platform.audit.api;

import java.util.List;
import java.util.Objects;
import mailuo.workbench.platform.evidence.api.EvidenceReference;
import mailuo.workbench.platform.submission.api.Receipt;

/** 从同一份权威修订取出的回执及证据目录；可按回执标识重建审计视图。 */
public record SubmissionAuditFact(Receipt receipt, List<EvidenceReference> evidence) {
    public SubmissionAuditFact {
        Objects.requireNonNull(receipt);
        evidence = List.copyOf(evidence);
    }
}
