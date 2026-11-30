package mailuo.workbench.ai.conversation.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class CapabilityClarificationTests {
  private final BusinessCapabilities.Candidates catalog = BusinessCapabilities.defaults().all();

  private static TurnIntent.Diagnostic object(String... ids) {
    return new TurnIntent.Diagnostic(TurnIntent.Gap.OBJECT, "", List.of(ids));
  }

  @Test void directlyOffersTheEmployeesTwoTypesInOriginalOrder() {
    assertEquals(Optional.of("你指的是客户还是合同？"), CapabilityClarification.objectQuestion(
        object("resource.customer", "resource.contract"), "客户和合同里面，那个编号指的是哪类？", catalog));
    assertEquals(Optional.of("你指的是合同还是客户？"), CapabilityClarification.objectQuestion(
        object(), "要向部门反馈，先核实这里指的是合同还是客户。", catalog));
  }

  @Test void prefersExactCompoundObjectAndSkipsRoleNames() {
    assertEquals(Optional.of("你指的是知识资料还是发票？"), CapabilityClarification.objectQuestion(
        object(), "客户经理说要查项目资料或发票。", catalog));
  }

  @Test void offersOnlyDeclaredObjectInputsOfTheCitedCapabilities() {
    assertTrue(CapabilityClarification.objectQuestion(object("contract.latest_signed","department.manager"),
        "我说的那个属于哪一类？",catalog).isEmpty());
    assertEquals(Optional.of("你指的是项目还是客户？"), CapabilityClarification.objectQuestion(
        object("resource.project", "resource.customer"), "项目里那个名字，请先核对类型。", catalog));
  }

  @Test void doesNotProposeAnExplicitlyExcludedObject() {
    assertTrue(CapabilityClarification.objectQuestion(object("resource.contract"),
        "不用查合同，我要核对发票。", catalog).isEmpty());
  }

  @Test void usesTheInputRoleEvenWithMultipleOtherKindsInTheTextOrResult() {
    var custom = new BusinessCapabilities.Definition("example.lookup", "示例领域", "隐藏示例名称", true,
        List.of("负责人姓名或编号"), List.of("PROJECT"), BusinessCapabilities.Mode.READ,List.of(),List.of("EMPLOYEE"),List.of("负责的项目"));
    var customCatalog = new BusinessCapabilities.Candidates(List.of(custom), true);
    assertEquals(Optional.of("你指的是哪位员工？可以告诉我名称或编号。"), CapabilityClarification.objectQuestion(
        object("example.lookup"), "这位同事名下的项目呢？", customCatalog));
    assertTrue(CapabilityClarification.objectQuestion(object(), "这位同事名下的项目呢？", customCatalog).isEmpty());
  }

  @Test void leavesUnrelatedDiagnosticsAndUnknownCandidatesAlone() {
    for (var gap : TurnIntent.Gap.values()) {
      if (gap != TurnIntent.Gap.OBJECT) assertTrue(CapabilityClarification.objectQuestion(
          new TurnIntent.Diagnostic(gap, "合同", List.of("resource.project")), "合同还是项目？", catalog).isEmpty());
    }
    assertTrue(CapabilityClarification.objectQuestion(object("conversation.general", "unknown.lookup"), "这指哪个？", catalog).isEmpty());
  }
}
