package mailuo.workbench.business.fileverification.application;

import java.util.List;
import java.util.Locale;
import mailuo.workbench.business.filework.api.FileWork;
import mailuo.workbench.platform.workflow.api.SopDefinition;
import mailuo.workbench.platform.workflow.api.WorkUnit;

public final class FileVerificationUnit {
  private static final SopDefinition.Step INFORMATION = new SopDefinition.Step("file.information", 1);
  private static final WorkUnit.Contract<FileWork.Result> REPORT =
      new WorkUnit.Contract<>("file-information.v1", FileWork.Result.class);

  private FileVerificationUnit() {}

  public static WorkUnit<FileWork.Result, FileWork.Result> information() {
    return WorkUnit.pure(INFORMATION.unitId(), INFORMATION.version(), "生成文件核验信息", FileWork.RECEIPT, REPORT,
        input -> {
          var receipt = input.receipt();
          String fileName = receipt.fileName();
          int dot = fileName.lastIndexOf('.');
          String extension = dot > 0 ? fileName.substring(dot + 1).toLowerCase(Locale.ROOT) : "";
          String escapedName = fileName.replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "\\r");
          String checksumLine = (escapedName.equals(fileName) ? "" : "\\") + receipt.sha256() + " *" + escapedName;
          return new FileWork.Result(receipt, new FileWork.Information(extension, checksumLine));
        });
  }

  public static SopDefinition example() {
    return new SopDefinition("file-submit-info", 1, "文件提交与核验信息", List.of(FileWork.SUBMIT, INFORMATION));
  }
}
