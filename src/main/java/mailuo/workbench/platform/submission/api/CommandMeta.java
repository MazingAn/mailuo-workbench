package mailuo.workbench.platform.submission.api;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;
import java.util.regex.Pattern;

/** 随业务修订持久化的确认信息。新建使用稳定的目标标识及预期版本 0。 */
public record CommandMeta(Key key, long expectedVersion, String ruleVersion, String requestSha256) {
    private static final Pattern DIGEST = Pattern.compile("[0-9a-f]{64}");

    public CommandMeta {
        Objects.requireNonNull(key);
        requireText(ruleVersion, "ruleVersion");
        if (expectedVersion < 0 || requestSha256 == null || !DIGEST.matcher(requestSha256).matches()) {
            throw new IllegalArgumentException("Invalid expected version or request digest");
        }
    }

    /** 在受信入口从原始请求体计算；不能用反序列化后重新编码的请求代替。 */
    public static CommandMeta fromRequest(Key key, long expectedVersion, String ruleVersion, byte[] requestBody) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(requestBody);
            return new CommandMeta(key, expectedVersion, ruleVersion, HexFormat.of().formatHex(digest));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /** 权威修订的完整幂等作用域。employeeId 由受信入口从当前员工会话取得。 */
    public record Key(String employeeId, String action, String resourceType, String resourceId, String idempotencyKey) {
        public Key {
            requireText(employeeId, "employeeId");
            requireText(action, "action");
            requireText(resourceType, "resourceType");
            requireText(resourceId, "resourceId");
            requireText(idempotencyKey, "idempotencyKey");
        }
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " is required");
        }
    }
}
