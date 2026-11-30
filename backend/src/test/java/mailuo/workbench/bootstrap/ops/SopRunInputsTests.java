package mailuo.workbench.bootstrap.ops;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.Set;
import mailuo.workbench.business.contracts.adapter.in.ContractSubmissionEntry;
import mailuo.workbench.business.contracts.application.ContractSubmissionUnit;
import mailuo.workbench.business.crm.adapter.in.CustomerCreationEntry;
import mailuo.workbench.business.crm.application.CustomerCreationUnit;
import mailuo.workbench.business.filework.adapter.in.FileUploadEntry;
import mailuo.workbench.business.filework.api.FileWork;
import mailuo.workbench.platform.approval.adapter.in.WorkItemEntry;
import mailuo.workbench.platform.approval.api.WorkItem;
import mailuo.workbench.platform.directory.api.DirectoryQuery.Position;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.ContentLabel;
import mailuo.workbench.platform.identity.application.AccessControl;
import mailuo.workbench.platform.identity.api.AccessDenied;
import mailuo.workbench.platform.task.adapter.in.TaskCreationEntry;
import mailuo.workbench.platform.task.api.TaskCreation;
import mailuo.workbench.platform.workflow.api.SopInputHandler;
import mailuo.workbench.platform.workflow.api.SopDefinition;
import mailuo.workbench.platform.workflow.api.WorkUnit.Contract;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class SopRunInputsTests {
  private final Actor employee = new Actor("employee", false, Set.of(), List.of());
  private final Position position = new Position("post", "业务岗", "a", Set.of());
  private final SopDefinition sop = new SopDefinition("fixture", 1, "入口测试", List.of(new SopDefinition.Step("fixture", 1)));

  @Test void rejectsDuplicateOrMismatchedContracts() {
    var task = new TaskCreationEntry();
    var registry = new SopRunInputs(List.of(task));
    assertThrows(IllegalStateException.class, () -> new SopRunInputs(List.of(task, new TaskCreationEntry())));
    var wrongType = new Contract<>(TaskCreation.INPUT.id(), String.class);
    assertThrows(IllegalArgumentException.class, () -> registry.require(wrongType));
    assertFalse(registry.canRunAt(wrongType, employee, position));
    assertThrows(IllegalArgumentException.class, () -> registry.require(new Contract<>("other", TaskCreation.class)));
  }

  @Test void approvalRequiresAdminOnlyForDirectEntryAndValidatesMediaType() throws Exception {
    var access = new AccessControl(null, null, null);
    var registry = new SopRunInputs(List.of(new WorkItemEntry(access), new FileUploadEntry(access)));
    assertThrows(AccessDenied.class, () -> registry.admit(sop, WorkItem.INPUT, employee, null));
    var standing = registry.admit(sop, WorkItem.INPUT, employee, position);
    assertNotNull(registry.admit(sop, WorkItem.INPUT, new Actor("admin", true), null));
    var item = (WorkItem) standing.readJson(JsonMapper.builder().build().readTree("""
        {"requestKey":"approval-1","title":"核对","goal":"确认合同"}
        """));
    assertEquals("approval-1", registry.requestKey(WorkItem.INPUT, item));
    assertFalse(registry.usesBusinessIdentity(WorkItem.INPUT));
    var bytes = new ByteArrayInputStream(new byte[]{1, 2});
    var upload = new SopInputHandler.Upload("file-1", "测试.bin", bytes, List.of("TECHNICAL", "FINANCE"));
    assertThrows(IllegalArgumentException.class, () -> standing.readFile(upload));
    assertThrows(AccessDenied.class, () -> registry.admit(sop, FileWork.UPLOAD, employee, position));
    var file = registry.admit(sop, FileWork.UPLOAD, employee, null);
    assertThrows(IllegalArgumentException.class, () -> file.readJson(null));
    var input = (FileWork.Input) file.readFile(upload);
    assertEquals(Set.of(ContentLabel.FINANCE, ContentLabel.TECHNICAL), input.labels());
    assertEquals("file-1", registry.requestKey(FileWork.UPLOAD, input));
    assertEquals("{\"fileName\":\"测试.bin\",\"labels\":[\"FINANCE\",\"TECHNICAL\"]}",
        JsonMapper.builder().build().writeValueAsString(registry.fingerprintInput(FileWork.UPLOAD, input)));
    assertEquals(2, bytes.available());
    assertThrows(IllegalArgumentException.class, () -> file.readFile(
        new SopInputHandler.Upload("file-2", "测试.bin", bytes, List.of("unknown"))));
  }

  @Test void identifiesFormsWithoutAnIndependentRequestKey() {
    var registry = new SopRunInputs(List.of(new TaskCreationEntry(), new CustomerCreationEntry(null),
        new ContractSubmissionEntry(null)));
    assertTrue(registry.usesBusinessIdentity(TaskCreation.INPUT));
    assertTrue(registry.usesBusinessIdentity(CustomerCreationUnit.INPUT));
    assertTrue(registry.usesBusinessIdentity(ContractSubmissionUnit.INPUT));
  }
}
