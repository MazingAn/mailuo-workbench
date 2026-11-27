package mailuo.workbench.platform.identity.application;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

final class WorkstationPasswords {
    private static final int ITERATIONS = 600_000;
    private static final String FORMAT = "pbkdf2-sha256$600000$";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder ENCODER = Base64.getEncoder();
    // 用户名不存在时仍执行一次同成本的散列。
    private static final String DUMMY = FORMAT + ENCODER.encodeToString(new byte[16])
            + "$" + ENCODER.encodeToString(new byte[32]);

    private WorkstationPasswords() {}

    static String hash(char[] password) {
        if (password == null || password.length < 12 || password.length > 256) {
            throw new IllegalArgumentException("密码长度须为 12 到 256 个字符");
        }
        byte[] salt = new byte[16];
        RANDOM.nextBytes(salt);
        return FORMAT + ENCODER.encodeToString(salt) + "$" + ENCODER.encodeToString(derive(password, salt));
    }

    static boolean matches(char[] password, String stored) {
        if (password == null || password.length == 0 || password.length > 256) {
            return false;
        }
        String encoded = stored == null ? DUMMY : stored;
        if (!encoded.startsWith(FORMAT)) {
            return false;
        }
        String[] parts = encoded.substring(FORMAT.length()).split("\\$", -1);
        if (parts.length != 2) {
            return false;
        }
        byte[] salt;
        byte[] expected;
        try {
            salt = Base64.getDecoder().decode(parts[0]);
            expected = Base64.getDecoder().decode(parts[1]);
        } catch (IllegalArgumentException malformed) {
            return false;
        }
        if (salt.length != 16 || expected.length != 32) {
            return false;
        }
        byte[] actual = derive(password, salt);
        try {
            return MessageDigest.isEqual(expected, actual) && stored != null;
        } finally {
            Arrays.fill(actual, (byte) 0);
        }
    }

    private static byte[] derive(char[] password, byte[] salt) {
        var key = new PBEKeySpec(password, salt, ITERATIONS, 256);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(key).getEncoded();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("JVM 无法计算工作站密码散列", e);
        } finally {
            key.clearPassword();
        }
    }
}
