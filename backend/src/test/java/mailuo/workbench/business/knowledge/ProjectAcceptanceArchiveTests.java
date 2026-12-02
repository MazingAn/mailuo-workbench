package mailuo.workbench.business.knowledge;

import static org.junit.jupiter.api.Assertions.*;
import java.io.*;
import java.time.Clock;
import java.util.*;
import mailuo.workbench.business.knowledge.api.KnowledgeFile.*;
import mailuo.workbench.business.knowledge.api.ProjectMaterials.*;
import mailuo.workbench.business.knowledge.application.*;
import mailuo.workbench.business.knowledge.port.out.*;
import mailuo.workbench.platform.evidence.api.*;
import mailuo.workbench.platform.identity.api.*;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ProjectAcceptanceArchiveTests {
  private final Actor actor = new Actor("employee");
  private final SourceContract contract = new SourceContract("contract", "HT-01", "验收合同");
  private boolean linked = true, contractReadable = true, writable = true;
  private boolean explicitRead = true, activeEmployee = true, finance;
  private Review retrospective;
  private int sourceLookups;
  private Runnable afterExtraction = () -> {};
  private final KnowledgeProjects projects = new KnowledgeProjects() {
    public Scope requireReadable(Actor caller, String id) {
      return new Scope(id, "dept", "owner", "general", 1, List.of(new Section("closure", "验收与复盘", "验收记录")));
    }
    public List<LinkedProject> confirmedForContract(Actor caller, String id) {
      if (!contractReadable) throw new AccessDenied();
      return linked ? List.of(new LinkedProject("a", "甲项目", "dept", "owner"),
          new LinkedProject("b", "乙项目", "other", "owner"),
          new LinkedProject("c", "丙项目", "dept", "readonly")) : List.of();
    }
    public Optional<SourceContract> confirmedContract(Actor caller, String project, String id) {
      sourceLookups++;
      if (!contractReadable || !contract.id().equals(id)) throw new AccessDenied();
      return linked ? Optional.of(contract) : Optional.empty();
    }
  };
  private final ResourceAccess access = new ResourceAccess() {
    public boolean permits(Actor caller, String action, String department, String owner) {
      return department.equals("dept") && (action.equals("knowledge.read") ? explicitRead : writable && owner.equals("owner"));
    }
    public void require(Actor caller, String action, String department, String owner) {
      if (!permits(caller, action, department, owner)) throw new AccessDenied();
    }
  };
  private final ProjectKnowledgeAccess knowledgeAccess = new ProjectKnowledgeAccess(access, caller -> activeEmployee,
      (caller, labels) -> finance && labels.equals(Set.of(ContentLabel.FINANCE)));
  private final ProjectKnowledge knowledge = new ProjectKnowledge(projects, new KnowledgeStore() {
    public Space initialize(Space space) { return space; }
    public boolean replace(Space space, long version) { throw new UnsupportedOperationException(); }
  }, knowledgeAccess, Clock.systemUTC());
  private final List<ProjectMaterialsStore.Stored> saved = new ArrayList<>();
  private final ProjectMaterialsService materials = new ProjectMaterialsService(knowledge, projects, new ProjectMaterialsStore() {
    public List<Document> list(String project) { return saved.stream().map(Stored::document).toList(); }
    public Optional<Stored> document(String id) { return saved.stream().filter(d -> d.document().id().equals(id)).findFirst(); }
    public void insert(Stored item) { saved.add(item); }
    public Optional<Review> review(String id) { return Optional.ofNullable(retrospective); }
    public boolean save(Review item, long version) { throw new UnsupportedOperationException(); }
  }, new OriginalFiles() {
    public OriginalBlob put(InputStream source) throws IOException { return new OriginalBlob("0".repeat(64), source.readAllBytes().length); }
    public InputStream openVerified(OriginalBlob blob) { throw new UnsupportedOperationException(); }
  }, (name, bytes) -> {
    afterExtraction.run();
    return new ProjectMaterialText.Extracted("已核验", null);
  }, knowledgeAccess, Clock.systemUTC());

  private Document upload(String source) throws IOException {
    return materials.upload(actor, "a", new Upload("验收.txt", "验收", "closure", null, List.of(), source),
        new ByteArrayInputStream(new byte[]{1}));
  }

  @Test void sharedProjectReadFiltersFinanceBeforeLimitingAndRechecksEveryReference() throws IOException {
    for (var financeTag : List.of("财务", " Finance ")) {
      materials.upload(actor,"a",new Upload("验收.txt","验收金额","closure",null,List.of(financeTag),null),
          new ByteArrayInputStream(new byte[]{1}));
    }
    var shared = upload(null);
    var protectedId = saved.getFirst().document().id();
    explicitRead = false;
    assertFalse(knowledge.openForViewer(actor,"a",null).canUpload());
    assertEquals(List.of(shared),materials.list(actor,"a"));
    assertEquals(List.of(shared),materials.searchLabels(actor,Set.of("a"),"验收",1));
    assertEquals(shared.id(),materials.stageSources(actor,"a","验收",null,List.of("closure")).getFirst().id());
    assertEquals(shared,materials.detail(actor,"a",shared.id()).document());
    assertThrows(AccessDenied.class,() -> materials.detail(actor,"a",protectedId));
    assertThrows(AccessDenied.class,() -> materials.document(actor,"a",protectedId));
    assertThrows(AccessDenied.class,() -> materials.original(actor,"a",protectedId));
    assertThrows(AccessDenied.class,() -> upload(null));
    assertThrows(AccessDenied.class,() -> materials.list(new Actor("scoped", false, Set.of("knowledge.read")),"a"));
    retrospective = new Review("a",1,"未发布",null,null,null,null,List.of(shared.id()),false,"owner",null);
    assertNull(materials.review(actor,"a").expected());
    retrospective = new Review("a",2,"可能引述金额",null,null,null,null,List.of(protectedId),true,"owner",null);
    assertThrows(AccessDenied.class,() -> materials.review(actor,"a"));
    finance = true;
    assertThrows(AccessDenied.class,() -> materials.detail(actor,"a",protectedId));
    explicitRead = true;
    assertEquals(3,materials.list(actor,"a").size());
    assertEquals(protectedId,materials.detail(actor,"a",protectedId).document().id());
    assertEquals(retrospective,materials.review(actor,"a"));
    finance = false;
    assertThrows(AccessDenied.class,() -> materials.document(actor,"a",protectedId));
    assertThrows(AccessDenied.class,() -> materials.review(actor,"a"));
    activeEmployee = false;
    assertThrows(AccessDenied.class,() -> materials.document(actor,"a",shared.id()));
  }

  @Test void onlyOffersReadableWritableConfirmedTargets() {
    assertEquals(List.of(new ArchiveTarget("a", "甲项目")), knowledge.archiveTargets(actor, contract.id()));
    writable = false;
    assertTrue(knowledge.archiveTargets(actor, contract.id()).isEmpty());
    assertThrows(AccessDenied.class, () -> knowledge.openForViewer(actor, "a", contract.id()));
    assertFalse(knowledge.openForViewer(actor, "a", null).canUpload());
    contractReadable = false;
    assertThrows(AccessDenied.class, () -> knowledge.archiveTargets(actor, contract.id()));
  }

  @Test void opensWithVerifiedSourceAndKeepsExistingSpaceResponseFields() {
    var json = JsonMapper.builder().build().valueToTree(knowledge.openForViewer(actor, "a", contract.id()));
    assertEquals("closure", json.path("sections").get(0).path("code").asString());
    assertEquals("HT-01", json.path("sourceContract").path("number").asString());
    assertTrue(json.path("canUpload").asBoolean());
    linked = false;
    assertTrue(knowledge.archiveTargets(actor, contract.id()).isEmpty());
    assertThrows(IllegalArgumentException.class, () -> knowledge.openForViewer(actor, "a", contract.id()));
  }

  @Test void uploadChecksCurrentLinkAndKnowledgeAccessAfterExtraction() {
    afterExtraction = () -> linked = false;
    assertThrows(IllegalArgumentException.class, () -> upload(contract.id()));
    linked = true;
    afterExtraction = () -> writable = false;
    assertThrows(AccessDenied.class, () -> upload(contract.id()));
    assertTrue(saved.isEmpty());
  }

  @Test void keepsVerifiedSourceWithTheOriginalAndAllowsOrdinaryProjectUploads() throws IOException {
    var document = upload(contract.id());
    assertEquals("closure", document.section());
    assertEquals(document, materials.list(actor, "a").getFirst());
    assertEquals(contract.id(), saved.getFirst().sourceContractId());
    assertEquals(1, saved.getFirst().original().size());
    assertEquals(1L, document.sizeBytes());
    assertEquals(1L, materials.detail(actor,"a",document.id()).document().sizeBytes());
    contractReadable = false;
    upload(null);
    assertNull(saved.getLast().sourceContractId());
  }

  @Test void onlyDetailShowsTheCurrentlyReadableLinkedSourceAndNeverAddsItToTheList() throws IOException {
    var archived = upload(contract.id());
    var ordinary = upload(null);
    var json = JsonMapper.builder().build();
    sourceLookups = 0;
    var rows = json.valueToTree(materials.list(actor, "a"));
    assertFalse(rows.get(0).has("sourceContract"));
    assertFalse(json.valueToTree(materials.detail(actor, "a", ordinary.id())).has("sourceContract"));
    assertEquals(0, sourceLookups);
    var visible = json.valueToTree(materials.detail(actor, "a", archived.id()));
    assertEquals(archived.id(), visible.path("id").asString());
    assertEquals(contract.number(), visible.path("sourceContract").path("number").asString());
    writable = false;
    assertEquals(contract, materials.detail(actor, "a", archived.id()).sourceContract());
    contractReadable = false;
    var hidden = json.valueToTree(materials.detail(actor, "a", archived.id()));
    assertFalse(hidden.has("sourceContract"));
    assertEquals(archived.title(), hidden.path("title").asString());
    contractReadable = true; linked = false;
    assertNull(materials.detail(actor, "a", archived.id()).sourceContract());
    assertThrows(AccessDenied.class, () -> materials.detail(actor, "b", archived.id()));
  }
}
