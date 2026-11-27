package mailuo.workbench.platform.submission.port.out;

import java.util.Optional;
import java.util.Set;
import mailuo.workbench.platform.evidence.api.OriginalBlob;
import mailuo.workbench.platform.identity.api.ContentLabel;
import mailuo.workbench.platform.submission.api.CommandMeta;
import mailuo.workbench.platform.submission.api.ManualFiles.FileReceipt;
import mailuo.workbench.platform.submission.api.Receipt;

/** 一份修订保存原件引用、服务端身份和回执。插入竞争者读回同一请求的赢家。 */
public interface FileSubmissionStore {
  record Scope(String owner, String sopId, long sopVersion, String requestKey) {
    public CommandMeta.Key commandKey() {
      return new CommandMeta.Key(owner, "files.submit", "sop", sopId + "/" + sopVersion, requestKey);
    }
  }

  record Revision(Scope scope, Receipt receipt, String fileId, String fileName, OriginalBlob original,
                  Set<ContentLabel> labels) {
    public Revision { labels = Set.copyOf(labels); }

    public Revision(Scope scope, Receipt receipt, String fileId, String fileName, OriginalBlob original) {
      this(scope, receipt, fileId, fileName, original, Set.of());
    }

    public FileReceipt view() {
      return new FileReceipt(receipt.receiptId(), fileId, receipt.version(), scope.owner(),
          fileName, original.sha256(), original.size(), receipt.committedAt(), scope.sopId(), scope.sopVersion(), labels);
    }
  }

  Optional<Revision> byRequest(Scope scope);

  Optional<Revision> byReceipt(String owner, String receiptId);

  Optional<Revision> byFile(String owner, String fileId);

  Revision insertOrGet(Revision candidate);
}
