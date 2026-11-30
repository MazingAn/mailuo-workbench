package mailuo.workbench.business.filework.api;

import java.io.InputStream;
import java.util.Objects;
import java.util.Set;
import mailuo.workbench.platform.identity.api.ContentLabel;
import mailuo.workbench.platform.submission.api.ManualFiles.FileReceipt;
import mailuo.workbench.platform.workflow.api.SopDefinition;
import mailuo.workbench.platform.workflow.api.WorkUnit;

public final class FileWork {
  public static final WorkUnit.Contract<Result> RECEIPT = new WorkUnit.Contract<>("file-receipt.v1", Result.class);
  public static final WorkUnit.Contract<Input> UPLOAD = new WorkUnit.Contract<>("file-upload.v1", Input.class);
  public static final SopDefinition.Step SUBMIT = new SopDefinition.Step("file.submit", 1);

  private FileWork() {}

  public record Input(String requestKey, String fileName, InputStream bytes, Set<ContentLabel> labels) {
    public Input {
      Objects.requireNonNull(bytes);
      labels = Set.copyOf(labels);
    }

    public Input(String requestKey, String fileName, InputStream bytes) {
      this(requestKey, fileName, bytes, Set.of());
    }
  }

  public record Information(String extension, String checksumLine) {}

  public record Result(FileReceipt receipt, Information information) {
    public Result { Objects.requireNonNull(receipt); }
  }
}
