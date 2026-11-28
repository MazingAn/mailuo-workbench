package mailuo.workbench.bootstrap.wiring;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;

/** Bind otherwise identical visible names to their selected identities. Fits exactly in a JSON number. */
final class AmountEvidenceVersion {
  private AmountEvidenceVersion() {}
  static long of(List<String> identities) {
    try {
      var hash = MessageDigest.getInstance("SHA-256");
      for (var id : identities) {
        var bytes = id.getBytes(StandardCharsets.UTF_8);
        hash.update(ByteBuffer.allocate(4).putInt(bytes.length).array());
        hash.update(bytes);
      }
      return ByteBuffer.wrap(hash.digest()).getLong() >>> 12;
    } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
  }
}
