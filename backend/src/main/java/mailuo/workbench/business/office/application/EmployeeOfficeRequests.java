package mailuo.workbench.business.office.application;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.List;
import mailuo.workbench.business.office.api.OfficeRequest;
import mailuo.workbench.business.office.port.out.OfficeRequestStore;
import mailuo.workbench.business.office.port.out.OfficeRequestStore.Submission;
import mailuo.workbench.platform.approval.api.Approvals;
import mailuo.workbench.platform.approval.api.WorkItem;
import mailuo.workbench.platform.evidence.api.OriginalFiles;
import mailuo.workbench.platform.workflow.api.SopDefinition;
import mailuo.workbench.platform.workflow.api.WorkUnit;

public final class EmployeeOfficeRequests {
  public static final WorkUnit.Contract<OfficeRequest.Input> INPUT = new WorkUnit.Contract<>("employee.office-request.v1", OfficeRequest.Input.class);
  private static final String STEP = "employee.office-request.record";
  private final OfficeRequestStore store;
  private final OriginalFiles originals;

  public EmployeeOfficeRequests(OfficeRequestStore store, OriginalFiles originals) {
    this.store = store;
    this.originals = originals;
  }
  public static SopDefinition sop(SopDefinition.Step review) {
    return new SopDefinition(OfficeRequest.PROCESS, 1, "员工办公申请", List.of(new SopDefinition.Step(STEP, 1), review));
  }
  public WorkUnit<OfficeRequest.Input, WorkItem> record() {
    return WorkUnit.recoverable(STEP, 1, "登记本人办公申请", INPUT, WorkItem.INPUT, this::write, this::read);
  }
  private WorkItem write(WorkUnit.Context context, OfficeRequest.Input input) throws IOException {
    var file = input.receipt();
    var blob = file == null ? null : originals.put(new ByteArrayInputStream(file.content()));
    var saved = store.put(new Submission(context.runId(), context.actor().employeeId(), input.details(),
        file == null ? null : file.filename(), blob));
    return item(saved, input);
  }
  private WorkItem read(WorkUnit.Context context, OfficeRequest.Input input) {
    var saved = store.find(context.runId()).filter(s -> s.employeeId().equals(context.actor().employeeId()))
        .orElseThrow(() -> new IllegalStateException("已登记的申请材料不存在"));
    return item(saved, input);
  }
  private static WorkItem item(Submission saved, OfficeRequest.Input input) {
    var details = saved.details();
    var ref = new WorkItem.ResourceRef(saved.original() == null ? "office-request" : "office-receipt", saved.id(), 1);
    return new WorkItem(input.requestKey().toString(), details.title(), details.reason(), details.description(saved.filename()),
        List.of(ref), "", "");
  }

  /** 只接受已由审批域校验过当前访问权的审批单；只返回其真实提交人固定版本的原件。 */
  public OfficeRequest.Receipt receipt(Approvals.Request approval) throws IOException {
    if (!OfficeRequest.PROCESS.equals(approval.sopId()) || approval.sopVersion() != 1)
      throw new IllegalArgumentException("此审批单没有报销凭据原件");
    var ref = approval.item().attachments().stream().filter(r -> r.domain().equals("office-receipt") && r.version() == 1)
        .findFirst().orElseThrow(() -> new IllegalArgumentException("此审批单没有报销凭据原件"));
    var saved = store.find(ref.id()).filter(s -> s.employeeId().equals(approval.submittedBy()) && s.original() != null)
        .orElseThrow(() -> new IllegalStateException("找不到该申请的原件"));
    try (var bytes = originals.openVerified(saved.original())) {
      return new OfficeRequest.Receipt(saved.filename(), bytes.readNBytes(OfficeRequest.MAX_RECEIPT_BYTES + 1));
    }
  }
}
