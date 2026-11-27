package mailuo.workbench.business.filework.application;

import java.util.List;
import mailuo.workbench.business.filework.api.FileWork;
import mailuo.workbench.platform.submission.api.ManualFiles;
import mailuo.workbench.platform.workflow.api.SopDefinition;
import mailuo.workbench.platform.workflow.api.WorkUnit;

public final class FileWorkUnits {
  private FileWorkUnits() {}

  public static WorkUnit<FileWork.Input, FileWork.Result> submit(ManualFiles files) {
    return WorkUnit.recoverable(FileWork.SUBMIT.unitId(), FileWork.SUBMIT.version(), "提交文件", FileWork.UPLOAD,
        FileWork.RECEIPT, (context, input) -> new FileWork.Result(files.submit(context.actor(),
            context.sopId(), context.sopVersion(), input.requestKey(), input.fileName(), input.bytes(), input.labels()), null),
        (context, input) -> new FileWork.Result(files.readSubmission(context.actor(), context.sopId(),
            context.sopVersion(), input.requestKey(), input.fileName(), input.bytes(), input.labels()), null));
  }

  public static SopDefinition example() {
    return new SopDefinition("file-submit", 1, "文件提交", List.of(FileWork.SUBMIT));
  }
}
