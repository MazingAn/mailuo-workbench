package mailuo.workbench.platform.submission.api;

import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.Set;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.ContentLabel;

/** 工作单元传入服务端解析的员工与 SOP 版本。每个独立请求归档一份不可变文件。 */
public interface ManualFiles {
  record FileReceipt(String receiptId, String fileId, long version, String submittedBy,
      String fileName, String sha256, long size, Instant committedAt, String sopId, long sopVersion,
      Set<ContentLabel> labels) {
    public FileReceipt { labels = Set.copyOf(labels); }

    public FileReceipt(String receiptId, String fileId, long version, String submittedBy,
        String fileName, String sha256, long size, Instant committedAt, String sopId, long sopVersion) {
      this(receiptId, fileId, version, submittedBy, fileName, sha256, size, committedAt, sopId, sopVersion, Set.of());
    }
  }

  record OpenedFile(FileReceipt receipt, InputStream stream) implements AutoCloseable {
    @Override
    public void close() throws IOException {
      stream.close();
    }
  }

  final class Missing extends RuntimeException {
    public Missing() {
      super("文件或回执不存在");
    }
  }

  final class Conflict extends RuntimeException {
    public Conflict() {
      super("同一请求键已用于不同的文件名、内容或标签");
    }
  }

  default FileReceipt submit(Actor actor, String sopId, long sopVersion, String requestKey,
      String fileName, InputStream bytes) throws IOException {
    return submit(actor, sopId, sopVersion, requestKey, fileName, bytes, Set.of());
  }

  FileReceipt submit(Actor actor, String sopId, long sopVersion, String requestKey,
      String fileName, InputStream bytes, Set<ContentLabel> labels) throws IOException;

  FileReceipt readSubmission(Actor actor, String sopId, long sopVersion, String requestKey,
      String fileName, InputStream bytes, Set<ContentLabel> labels) throws IOException;

  FileReceipt receipt(Actor actor, String receiptId);

  FileReceipt byRequest(Actor actor, String sopId, long sopVersion, String requestKey);

  OpenedFile open(Actor actor, String fileId) throws IOException;
}
