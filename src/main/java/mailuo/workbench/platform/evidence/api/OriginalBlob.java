package mailuo.workbench.platform.evidence.api;

import java.util.regex.Pattern;

/** 已写入的原始字节；相同内容可被多个领域原件引用。 */
public record OriginalBlob(String sha256, long size) {
    private static final Pattern DIGEST = Pattern.compile("[0-9a-f]{64}");

    public OriginalBlob {
        if (sha256 == null || !DIGEST.matcher(sha256).matches()) {
            throw new IllegalArgumentException("Expected a lowercase SHA-256 digest");
        }
        if (size < 0) {
            throw new IllegalArgumentException("Negative original size");
        }
    }
}
