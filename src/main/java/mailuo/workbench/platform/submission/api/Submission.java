package mailuo.workbench.platform.submission.api;

import java.util.List;
import java.util.Objects;
import mailuo.workbench.platform.evidence.api.EvidenceReference;

/** 由领域提供已核对的不可变修订内容与该版使用的证据。 */
public record Submission<R>(CommandMeta command, R revision, List<EvidenceReference> evidence) {
    public Submission {
        Objects.requireNonNull(command);
        Objects.requireNonNull(revision);
        evidence = List.copyOf(evidence);
    }
}
