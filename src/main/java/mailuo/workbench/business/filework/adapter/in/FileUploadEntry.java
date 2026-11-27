package mailuo.workbench.business.filework.adapter.in;

import java.util.EnumSet;
import java.util.List;
import mailuo.workbench.business.filework.api.FileWork;
import mailuo.workbench.platform.directory.api.DirectoryQuery.Position;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.ContentLabel;
import mailuo.workbench.platform.identity.api.ResourceAccess;
import mailuo.workbench.platform.workflow.api.SopInputHandler;
import mailuo.workbench.platform.workflow.api.WorkUnit.Contract;

@SopInputHandler.Entry
public record FileUploadEntry(ResourceAccess access) implements SopInputHandler.File<FileWork.Input> {
  @Override public Contract<FileWork.Input> contract() { return FileWork.UPLOAD; }
  @Override public String requestKey(FileWork.Input input) { return input.requestKey(); }

  private record Metadata(String fileName, List<String> labels) {}

  @Override public Object fingerprintInput(FileWork.Input input) {
    return new Metadata(input.fileName(), input.labels().stream().map(Enum::name).sorted().toList());
  }

  @Override public boolean canRunDirect(Actor actor) { return true; }

  @Override public boolean canRunAt(Actor actor, Position position) {
    return access.permits(actor, "files.submit", null, actor.employeeId());
  }

  @Override public FileWork.Input decode(Upload upload) {
    var labels = EnumSet.noneOf(ContentLabel.class);
    for (var value : upload.labels()) {
      try {
        labels.add(ContentLabel.valueOf(value));
      } catch (IllegalArgumentException invalid) {
        throw new IllegalArgumentException("上传包含无效的内容标签");
      }
    }
    return new FileWork.Input(upload.requestKey(), upload.fileName(), upload.bytes(), labels);
  }
}
