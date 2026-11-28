package mailuo.workbench.bootstrap.wiring;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import mailuo.workbench.ai.conversation.api.ResourceContext.Label;
import mailuo.workbench.ai.conversation.api.ResourceContext.Ref;
import mailuo.workbench.ai.conversation.api.ResourceContext.Summary;
import mailuo.workbench.ai.conversation.application.ResourceContexts;
import mailuo.workbench.ai.conversation.application.TurnIntent;
import mailuo.workbench.ai.conversation.port.out.ResourceProvider;
import mailuo.workbench.platform.identity.api.AccessDenied;
import mailuo.workbench.platform.identity.api.Actor;
import org.junit.jupiter.api.Test;

class TurnResourceLookupTests {
  private final Actor employee = new Actor("alice");

  private static Label label(String kind, String id, String title, String detail) {
    return new Label(new Ref(kind, id), title, detail, List.of(), 1);
  }

  private ResourceProvider provider(String kind, List<Label> labels, Function<String, Summary> resolve) {
    return new ResourceProvider() {
      public String kind() { return kind; }
      public List<Label> exact(Actor actor, List<String> terms, int limit) {
        assertEquals(employee, actor);
        return labels.stream().filter(label -> terms.stream().anyMatch(term -> term.equalsIgnoreCase(label.title())
            || !kind.equals("PROJECT") && term.equalsIgnoreCase(label.detail()))).limit(limit).toList();
      }
      public List<Label> search(Actor actor, String query, int limit) {
        assertEquals(employee, actor);
        String needle = query.toLowerCase(Locale.ROOT);
        return labels.stream().filter(label -> label.title().toLowerCase(Locale.ROOT).contains(needle)
            || label.detail().toLowerCase(Locale.ROOT).contains(needle)).limit(limit).toList();
      }
      public Summary resolve(Actor actor, String id) {
        assertEquals(employee, actor);
        return resolve.apply(id);
      }
    };
  }

  private TurnResourceLookup lookup(ResourceProvider... providers) {
    return new TurnResourceLookup(new ResourceContexts(List.of(providers), Clock.systemUTC()));
  }

  @Test void uniqueExactNameWinsAmongNearMatchesAndPreservesSourceFacts() {
    var exact = label("PROJECT", "p1", "江城", "工程");
    var other = label("PROJECT", "p2", "江城二期", "工程");
    var source = new Summary(exact, "进度 30%");
    var lookup = lookup(provider("PROJECT", List.of(other, exact), id -> {
      assertEquals("p1", id);
      return source;
    }));
    assertEquals(source, lookup.lookup(employee, "PROJECT", " 江城 "));
  }

  @Test void aTitleOrBusinessNumberMustIdentifyTheSameSingleContract() {
    var first = label("CONTRACT", "c1", "同名合同", "HT-001");
    var second = label("CONTRACT", "c2", "同名合同", "HT-002");
    var source = new Summary(second, "已签署");
    var lookup = lookup(provider("CONTRACT", List.of(first, second), id -> {
      assertEquals("c2", id);
      return source;
    }));
    assertThrows(TurnIntent.Clarify.class, () -> lookup.lookup(employee, "CONTRACT", "同名合同"));
    assertEquals(source, lookup.lookup(employee, "CONTRACT", "ht-002"));
  }

  @Test void incompleteSearchCannotEstablishUniquenessEvenWithAnExactHit() {
    var labels = new ArrayList<Label>();
    labels.add(label("PROJECT", "exact", "江城", "模板"));
    for (int i = 0; i < 50; i++) labels.add(label("PROJECT", "p" + i, "江城", "模板"));
    labels.add(label("PROJECT", "also-exact", "江城", "模板"));
    var lookup = lookup(provider("PROJECT", labels, id -> fail("不应读取未消歧的项目")));
    assertThrows(TurnIntent.Clarify.class, () -> lookup.lookup(employee, "PROJECT", "江城"));
  }

  @Test void soleSubstringAndTemplateNameDoNotSelectAProject() {
    var project = label("PROJECT", "p", "江城立交改造", "工程建设");
    var lookup = lookup(provider("PROJECT", List.of(project), id -> fail("不应读取近似项目")));
    assertThrows(TurnIntent.Clarify.class, () -> lookup.lookup(employee, "PROJECT", "江城"));
    assertThrows(TurnIntent.Clarify.class, () -> lookup.lookup(employee, "PROJECT", "工程建设"));
  }

  @Test void permissionLossAfterSearchIsIndistinguishableFromNoVisibleMatch() {
    var customer = label("CUSTOMER", "private-id", "甲公司", "KH-001");
    var lookup = lookup(provider("CUSTOMER", List.of(customer), id -> { throw new AccessDenied(); }));
    var denied = assertThrows(TurnIntent.Clarify.class, () -> lookup.lookup(employee, "CUSTOMER", "kh-001"));
    var missing = assertThrows(TurnIntent.Clarify.class, () -> lookup.lookup(employee, "CUSTOMER", "其他"));
    assertEquals(missing.getMessage(), denied.getMessage());
    assertFalse(denied.getMessage().contains("甲公司"));
    assertFalse(denied.getMessage().contains("private-id"));
  }

  @Test void recordRenamedBetweenSearchAndResolveDoesNotSupplyAnotherSubjectsFacts() {
    var old = label("CUSTOMER", "cus", "原名公司", "KH-002");
    var changed = new Summary(label("CUSTOMER", "cus", "现名公司", "KH-002"), "新资料");
    var lookup = lookup(provider("CUSTOMER", List.of(old), id -> changed));
    assertThrows(TurnIntent.Clarify.class, () -> lookup.lookup(employee, "CUSTOMER", "原名公司"));
    assertEquals(changed, lookup.lookup(employee, "CUSTOMER", "KH-002"));
  }

  @Test void namedQueryReadsNoLinkedResources() {
    var project = label("PROJECT", "p", "江城", "工程");
    var readable = label("CONTRACT", "visible", "可见合同", "HT-01");
    var restricted = new Ref("CONTRACT", "hidden");
    var projectFacts = new Summary(project, "项目进度 20%", List.of(restricted, readable.reference()));
    var lookup = lookup(provider("PROJECT", List.of(project), id -> projectFacts),
        provider("CONTRACT", List.of(), id -> fail("点名项目时不能读取关联合同")));
    assertEquals(new Summary(project, projectFacts.text()),
        lookup.lookup(employee, "PROJECT", "江城"));
  }
}
