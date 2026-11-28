package mailuo.workbench.ai.conversation.application;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Clock;
import java.util.List;
import mailuo.workbench.ai.conversation.api.ResourceContext.Label;
import mailuo.workbench.ai.conversation.api.ResourceContext.Ref;
import mailuo.workbench.ai.conversation.api.ResourceContext.Summary;
import mailuo.workbench.ai.conversation.port.out.ResourceProvider;
import mailuo.workbench.platform.identity.api.AccessDenied;
import mailuo.workbench.platform.identity.api.Actor;
import org.junit.jupiter.api.Test;

class BusinessEvidenceTests {
  private final Actor alice = new Actor("alice"), bob = new Actor("bob");
  private final Ref contract = new Ref("CONTRACT", "c/#-原件");
  private final Ref customer = new Ref("CUSTOMER", "k");
  private final Ref hidden = new Ref("CUSTOMER", "unavailable");
  private boolean finance = true, customerReadable = true;
  private String title = "采购合同";

  private ResourceProvider contracts() {
    return new ResourceProvider() {
      public String kind() { return "CONTRACT"; }
      public List<Label> search(Actor actor, String query, int limit) {
        return List.of(new Label(contract, title, "HT-1", List.of("正式"), 3));
      }
      public void authorize(Actor actor, String id) { /* The header stays visible after finance access is lost. */ }
      public Summary resolve(Actor actor, String id) {
        var label = new Label(new Ref(kind(), id), title, "HT-1", List.of("正式"), 3);
        return new Summary(label, actor.equals(alice) && finance ? "金额 35000" : "已签署", List.of(customer, hidden));
      }
    };
  }

  private ResourceProvider customers() {
    return new ResourceProvider() {
      public String kind() { return "CUSTOMER"; }
      public List<Label> search(Actor actor, String query, int limit) { return List.of(); }
      public Summary resolve(Actor actor, String id) {
        if (!customerReadable || !customer.id().equals(id)) throw new AccessDenied();
        return new Summary(new Label(customer, "甲公司", "KH-1", List.of(), 1), "单位客户");
      }
    };
  }

  private final ResourceContexts contexts = new ResourceContexts(List.of(contracts(), customers()), Clock.systemUTC());

  private Ref contractEvidence() {
    var source = contexts.resolve(alice, List.of(contract)).resources().getFirst();
    assertEquals(List.of(customer), source.dependencies());
    return ResourceContexts.evidence(source);
  }

  @Test void singleNamedProjectAndItsProofNeverTraverseTheSharedCustomerToAnotherProject() {
    var a = new Ref("PROJECT","A");
    var b = new Ref("PROJECT","B");
    var customerReads = new java.util.concurrent.atomic.AtomicInteger();
    var source = new ResourceProvider() {
      public String kind() { return "PROJECT"; }
      public List<Label> search(Actor actor,String q,int limit) { return List.of(); }
      public Summary resolve(Actor actor,String id) { return fail("不能执行项目关系查询"); }
      public Summary primary(Actor actor,String id) {
        assertEquals(a.id(),id,"不能读取同客户项目 B");
        return new Summary(new Label(a,title,"实施项目",List.of(),2), "项目 A 实施中", List.of(customer));
      }
    };
    var shared = new ResourceProvider() {
      public String kind() { return "CUSTOMER"; }
      public List<Label> search(Actor actor,String q,int limit) { return List.of(); }
      public Summary resolve(Actor actor,String id) {
        customerReads.incrementAndGet();
        return new Summary(new Label(customer,"客户","",List.of(),1),"另一个项目",List.of(b));
      }
    };
    var resources = new ResourceContexts(List.of(source,shared), Clock.systemUTC());
    var single = resources.primary(alice,a);
    assertTrue(single.dependencies().isEmpty());
    var proof = ResourceContexts.primaryEvidence(single);
    assertTrue(proof.id().startsWith("p/PROJECT/A#"));
    assertEquals(List.of(proof),resources.authorized(alice,List.of(proof)));
    assertEquals(proof,resources.labels(alice,List.of(proof)).getFirst().reference());
    var bundle = resources.resolve(alice,List.of(proof));
    assertEquals(1,bundle.resources().size());
    assertEquals("项目 A 实施中",bundle.resources().getFirst().text());
    assertTrue(bundle.resources().getFirst().dependencies().isEmpty());
    assertEquals(0,customerReads.get());
    title = "项目 A 更名";
    assertTrue(resources.authorized(alice,List.of(proof)).isEmpty());
    assertEquals(List.of(proof),resources.resolve(alice,List.of(proof)).unavailable());
  }

  @Test void primaryProofFollowsVisibleFieldsOnlyAndCannotBeConvertedToALegacyProof() {
    var proof = ResourceContexts.primaryEvidence(contexts.primary(alice,contract));
    var employeeView = ResourceContexts.primaryEvidence(contexts.primary(bob,contract));
    assertHidden(bob,proof);
    customerReadable = false;
    assertEquals(List.of(proof),contexts.authorized(alice,List.of(proof)));
    finance = false;
    assertHidden(alice,proof);
    assertEquals(List.of(employeeView),contexts.authorized(bob,List.of(employeeView)));
    assertHidden(bob,new Ref(BusinessEvidence.KIND,employeeView.id().substring(2)));
  }

  private void assertHidden(Actor actor, Ref ref) {
    assertTrue(contexts.authorized(actor, List.of(ref)).isEmpty());
    assertTrue(contexts.labels(actor, List.of(ref)).isEmpty());
    var resolution = contexts.resolve(actor, List.of(ref));
    assertTrue(resolution.resources().isEmpty());
    assertEquals(List.of(ref), resolution.unavailable());
  }

  @Test void evidenceRechecksPerFieldAccessEvenWhenRecordVersionAndVisibilityStayUnchanged() {
    var evidence = contractEvidence();
    assertEquals(List.of(evidence), contexts.authorized(alice, List.of(evidence)));
    assertEquals(evidence, contexts.labels(alice, List.of(evidence)).getFirst().reference());
    assertEquals("金额 35000", contexts.resolve(alice, List.of(evidence)).resources().getFirst().text());
    assertHidden(bob, evidence);
    finance = false;
    assertEquals(List.of(contract), contexts.authorized(alice, List.of(contract)));
    assertHidden(alice, evidence);
  }

  @Test void revokingADependencyOrChangingTheVisibleTitleInvalidatesTheOriginalEvidence() {
    var evidence = contractEvidence();
    customerReadable = false;
    assertHidden(alice, evidence);
    var current = contexts.resolve(alice, List.of(contract)).resources().getFirst();
    assertTrue(current.dependencies().isEmpty());
    var reduced = ResourceContexts.evidence(current);
    assertEquals(List.of(reduced), contexts.authorized(alice, List.of(reduced)));
    title = "名称变更";
    assertHidden(alice, reduced);
  }

  @Test void hiddenDependencyIdsAreOmittedAndSyntheticEvidenceDoesNotAppearInResourceSearch() {
    var bundle = contexts.resolve(alice, List.of(contract));
    assertEquals(List.of(hidden), bundle.unavailable());
    assertEquals(List.of(customer), bundle.resources().getFirst().dependencies());
    var search = contexts.search(alice, "合同", null, 20);
    assertEquals(List.of("CONTRACT", "CUSTOMER"), search.kinds());
    assertEquals(List.of(contract), search.items().stream().map(Label::reference).toList());
    assertThrows(IllegalArgumentException.class, () -> contexts.search(alice, "", BusinessEvidence.KIND, 20));
  }

  @Test void longOriginalIdsRoundTripWhileInvalidHashesAndNestedEvidenceFailClosed() {
    var longRef = new Ref("CONTRACT", "很".repeat(256));
    var original = contexts.resolve(alice, List.of(longRef)).resources().getFirst();
    var evidence = ResourceContexts.evidence(original);
    assertTrue(evidence.id().length() > 256);
    assertTrue(ResourceContexts.validId(evidence));
    assertFalse(ResourceContexts.validId(new Ref("CONTRACT", longRef.id() + "多")));
    assertEquals(List.of(evidence), contexts.authorized(alice, List.of(evidence)));
    var attested = contexts.resolve(alice, List.of(evidence)).resources().getFirst();
    assertThrows(IllegalArgumentException.class, () -> ResourceContexts.evidence(attested));
    assertHidden(alice, new Ref(BusinessEvidence.KIND, "BUSINESS_EVIDENCE/fake#" + "A".repeat(43)));
    assertHidden(alice, new Ref(BusinessEvidence.KIND, "CONTRACT/no-hash"));
    assertHidden(alice, new Ref(BusinessEvidence.KIND, "CONTRACT/no-match#" + "A".repeat(43)));
  }
}
