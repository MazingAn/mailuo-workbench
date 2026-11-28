package mailuo.workbench.business.projects;

import static org.junit.jupiter.api.Assertions.*;
import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import com.mongodb.client.MongoClients;
import mailuo.workbench.business.projects.api.ProjectExecution.*;
import mailuo.workbench.business.projects.api.ProjectFile.*;
import mailuo.workbench.business.projects.api.ProjectReferences;
import mailuo.workbench.business.projects.application.*;
import mailuo.workbench.business.projects.port.out.*;
import mailuo.workbench.business.knowledge.api.ProjectMaterials.Document;
import mailuo.workbench.business.knowledge.api.ProjectMaterials.StageSource;
import mailuo.workbench.business.knowledge.adapter.out.mongo.MongoProjectMaterials;
import mailuo.workbench.business.knowledge.application.ProjectMaterialsService;
import mailuo.workbench.business.knowledge.application.ProjectKnowledgeAccess;
import mailuo.workbench.business.knowledge.port.out.*;
import mailuo.workbench.platform.directory.api.DirectoryRoster;
import mailuo.workbench.platform.identity.api.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import tools.jackson.databind.json.JsonMapper;

class ProjectStageCoachTests {
  private final Actor actor = new Actor("employee", false, Set.of("knowledge.read"));
  private boolean projectReadable = true, knowledgeReadable = true;
  private final ResourceAccess access = new ResourceAccess() {
    public boolean permits(Actor a, String action, String org, String owner) {
      return switch(action) {
        case "projects.read" -> projectReadable;
        case "knowledge.read" -> knowledgeReadable;
        default -> false;
      };
    }
    public void require(Actor a, String action, String org, String owner) {
      if (!permits(a, action, org, owner)) throw new AccessDenied();
    }
  };
  private static <T> T readOnly(Class<T> type, String operation, Function<Object[], Object> result) {
    return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) -> {
      if (!method.getName().equals(operation)) throw new AssertionError("Unexpected call: " + method);
      return result.apply(args);
    }));
  }
  @Test void initialAndSavedPlansSupplyOnlyTheSelectedProjectStageUnderCurrentReadGrant() {
    var template = new Template("software-development", 1, "软件开发", "",
        List.of(new Field("objective","项目目标","",Kind.TEXT,false,null,List.of())),
        List.of("需求调研","方案与原型"), List.of(new Section("requirements","需求与设计","")));
    var information = new Input(1, "隔离项目", "dept", "owner", "private-customer", template.id(), 1,
        Status.ACTIVE, Map.of("objective","分析夜班交接", "contractNumber","private-number"), Map.of(), List.of());
    var project = new Project("p",1,information,template,List.of(new ContractLink("private-contract",1,"","",null,null)),
        "owner", Instant.EPOCH, Instant.EPOCH);
    var projects = new Projects(readOnly(ProjectStore.class, "find", args ->
        Optional.ofNullable("p".equals(args[0]) ? project : null)),null,access,null,null,null,Clock.systemUTC());
    List<Plan> saved = new ArrayList<>();
    var execution = new ExecuteProjects(projects, readOnly(ProjectExecutionStore.class,"find", args -> saved.stream().findFirst()),
        access, readOnly(DirectoryRoster.class,"findPerson", args -> Optional.of(new DirectoryRoster.Person("owner","经办甲"))), Clock.systemUTC());
    var initial = execution.stageFacts(actor, "p", "phase-1");
    assertEquals("经办甲", initial.ownerName());
    assertEquals(List.of("requirements"), initial.relatedSections());
    assertEquals(execution.open(actor, "p").phaseGuides().get("phase-1"), initial.templateGuide());
    String serialized = JsonMapper.builder().build().writeValueAsString(initial);
    assertTrue(serialized.contains("分析夜班交接"));
    assertFalse(serialized.contains("private-"));
    assertThrows(IllegalArgumentException.class, () -> execution.stageFacts(actor, "p", "unsaved"));
    var steps = new ArrayList<>(execution.open(actor,"p").plan().steps());
    var renamed = new Step("phase-1","现场走访","旧版提示",StepState.IN_PROGRESS,"owner",null,null,"夜班访谈 B17",null);
    steps.set(0,renamed);
    steps.add(new Step("task","交付复查",null,StepState.TODO,"owner",null,null,null,null));
    saved.add(new Plan("p",4,true,steps,"owner",Instant.EPOCH));
    assertEquals(List.of("requirements"),execution.stageFacts(actor,"p","phase-1").relatedSections());
    assertEquals(renamed,execution.stageFacts(actor,"p","phase-1").selectedStep());
    var custom = execution.stageFacts(actor,"p","task");
    assertNull(custom.templateGuide());
    assertEquals("方案与原型",custom.previousStage());
    assertTrue(custom.historical());
    projectReadable = false;
    assertThrows(ProjectReferences.Missing.class, () -> execution.stageFacts(actor,"p","phase-1"));
  }

  @Test void materialsComeFromMatchingProjectSectionAndReadPermissionAndNeverExpandLinkedContracts() {
    var docs = List.of(
        doc("minutes","p","requirements","夜班访谈纪要 B17"),
        doc("commercial","p","contracts","需求调研补充合同"),
        doc("other","elsewhere","requirements","需求调研报告"),
        doc("out","p","development","上周发版"));
    var store = new ProjectMaterialsStore() {
      public List<Document> list(String id) { return docs.stream().filter(d -> d.projectId().equals(id)).toList(); }
      public Optional<Stored> document(String id) { return docs.stream().filter(d -> d.id().equals(id)).map(d -> new Stored(d,null,"secret-contract")).findFirst(); }
      public void insert(Stored item) { throw new AssertionError(); }
      public Optional<mailuo.workbench.business.knowledge.api.ProjectMaterials.Review> review(String id) { throw new AssertionError(); }
      public boolean save(mailuo.workbench.business.knowledge.api.ProjectMaterials.Review review, long version) { throw new AssertionError(); }
    };
    var perms = readOnly(KnowledgeProjects.class, "requireReadable",
        args -> new KnowledgeProjects.Scope((String)args[1],"dept","owner","software-development",1,List.of()));
    var materials = new ProjectMaterialsService(null,perms,store,null,null,
        new ProjectKnowledgeAccess(access, caller -> true, (caller, labels) -> false),Clock.systemUTC());
    var relevant = materials.stageSources(actor,"p","需求调研",null,List.of("requirements"));
    assertEquals(List.of("minutes"), relevant.stream().map(StageSource::id).toList());
    assertEquals("夜班访谈纪要 B17", relevant.getFirst().title());
    assertEquals(800, relevant.getFirst().excerpt().codePointCount(0,relevant.getFirst().excerpt().length()));
    assertTrue(materials.stageSources(actor,"p","非相关",null,List.of()).isEmpty());
    assertEquals("out", materials.stageSources(actor,"p","自定义行动","请核对上周发版",List.of()).getFirst().id());
    knowledgeReadable = false;
    assertThrows(AccessDenied.class, () -> materials.stageSources(actor,"p","需求调研",null,List.of("requirements")));
  }
  private Document doc(String id, String project, String section, String title) {
    return new Document(id,project,1,title+".txt",title,section,null,"示例".repeat(410),List.of(),null,actor.employeeId(),Instant.EPOCH);
  }

  @Test @EnabledIfEnvironmentVariable(named="MAILUO_DIRECTORY_TEST_MONGO",matches=".+")
  void queriesTheRequestedSectionBeforeLimitingAndIncludesLegacyLabels() {
    try (var client = MongoClients.create(System.getenv("MAILUO_DIRECTORY_TEST_MONGO"))) {
      var db = client.getDatabase("mailuo_qa_stage_sources_" + UUID.randomUUID().toString().replace("-",""));
      try {
        var store = new MongoProjectMaterials(db, JsonMapper.builder().build());
        store.insert(new ProjectMaterialsStore.Stored(doc("old","p","requirements","夜班访谈纪要 B17"),null,null));
        db.getCollection("project_knowledge_documents").updateOne(new org.bson.Document("_id","old"),
            new org.bson.Document("$unset",new org.bson.Document("section","")));
        for (int i=0;i<70;i++) store.insert(new ProjectMaterialsStore.Stored(doc("z"+i,"p","development","后续版本记录"),null,null));
        store.insert(new ProjectMaterialsStore.Stored(doc("other","other-project","requirements","需求材料"),null,null));
        assertEquals(List.of("old"),store.sectionLabels("p",List.of("requirements"),3,d -> true).stream().map(Document::id).toList());
        var protectedDoc = new Document("zzz","p",1,"访谈金额.txt","访谈金额","requirements",null,"财务摘要",
            List.of("财务"),null,actor.employeeId(),Instant.EPOCH);
        store.insert(new ProjectMaterialsStore.Stored(protectedDoc,null,null));
        assertEquals("old",store.searchLabels(Set.of("p"),"访谈",1,d -> !d.financeTagged()).getFirst().id());
        assertEquals("old",store.sectionLabels("p",List.of("requirements"),1,d -> !d.financeTagged()).getFirst().id());
      } finally { db.drop(); }
    }
  }
}
