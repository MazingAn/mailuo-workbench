package mailuo.workbench.platform.directory;

import static org.junit.jupiter.api.Assertions.*;
import java.lang.reflect.Proxy;
import java.time.*;
import java.util.*;
import mailuo.workbench.platform.directory.api.DirectoryQuery.*;
import mailuo.workbench.platform.directory.api.DirectoryRoster.PersonAppointments;
import mailuo.workbench.platform.directory.api.WorkplacePeople.ManagerStatus;
import mailuo.workbench.platform.directory.api.WorkplacePeople.DepartmentStatus;
import mailuo.workbench.platform.directory.application.*;
import mailuo.workbench.platform.directory.domain.EmployeeProfile;
import mailuo.workbench.platform.directory.port.out.DirectoryAdminStore;
import mailuo.workbench.platform.identity.api.*;
import org.junit.jupiter.api.Test;

class WorkplaceDirectoryTests {
  final Instant now=Instant.parse("2026-11-26T12:00:00Z");
  EmployeeProfile profile(EmployeeProfile.EmploymentStatus status){return new EmployeeProfile("sales",null,status,"13900000000","private@example.test",null,List.of(),List.of(),"私人人事备注");}
  DirectoryAdminStore store(List<Organization> organizations){
    var rows=List.of(
        new DirectoryAdminStore.PersonHistory(new Person("a","王臣"),profile(EmployeeProfile.EmploymentStatus.ACTIVE),List.of(new Appointment("a","sales","manager",now.minusSeconds(1),null),new Appointment("a","sales","future",now.plusSeconds(1),null))),
        new DirectoryAdminStore.PersonHistory(new Person("b","李明"),profile(EmployeeProfile.EmploymentStatus.ACTIVE),List.of()),
        new DirectoryAdminStore.PersonHistory(new Person("left","已离职"),profile(EmployeeProfile.EmploymentStatus.LEFT),List.of()),
        new DirectoryAdminStore.PersonHistory(new Person("admin","系统管理账号"),profile(EmployeeProfile.EmploymentStatus.ACTIVE),List.of()));
    return (DirectoryAdminStore)Proxy.newProxyInstance(getClass().getClassLoader(),new Class[]{DirectoryAdminStore.class},(proxy,method,args)->switch(method.getName()){
      case "findPerson" -> rows.stream().map(DirectoryAdminStore.PersonHistory::person).filter(p->p.id().equals(args[0])).findFirst();
      case "unavailableForWork" -> args[0].equals("left");
      case "availableAssignees" -> rows.stream().filter(r -> r.profile().employmentStatus()!=EmployeeProfile.EmploymentStatus.LEFT)
          .map(r -> new DirectoryAdminStore.Assignee(r.person().id(),r.person().displayName(),r.profile().homeOrganizationId())).toList();
      case "personAppointments" -> rows.stream().filter(r -> ((Collection<?>)args[0]).contains(r.person().id()))
          .map(r -> new PersonAppointments(r.person(), r.appointments().stream().filter(a -> a.effectiveAt((Instant)args[1])).toList())).toList();
      case "homeOrganizationOf" -> rows.stream().filter(r -> r.person().id().equals(args[0])).map(r -> r.profile().homeOrganizationId()).findFirst();
      case "allOrganizations" -> organizations;
      case "allPositions" -> List.of(new Position("manager","部门经理","sales",Set.of()),new Position("future","未来岗位","sales",Set.of()));
      default -> throw new UnsupportedOperationException(method.getName());
    });
  }
  WorkplaceDirectory directory(List<Organization> organizations){
    return new WorkplaceDirectory(store(organizations),()->Set.of("admin"),Clock.fixed(now,ZoneOffset.UTC));
  }
  final Organization sales=new Organization("sales","市场销售部",null,null,"a");
  final Actor reader=new Actor("a",false,Set.of("directory.read"));
  @Test void ordinaryEmployeeCanIdentifyCoworkersWithoutReadingPrivateProfiles(){
    var people=directory(List.of(sales));
    var rows=people.list(new Actor("a"));assertEquals(2,rows.size());
    var wang=people.require(new Actor("a"),"a");assertEquals("王臣",wang.name());assertEquals("市场销售部",wang.organizationName());assertEquals(List.of("部门经理"),wang.positions());
    assertEquals(List.of("市场销售部"),wang.managedDepartments());
    assertTrue(people.require(new Actor("a"),"b").managedDepartments().isEmpty());
    String json=tools.jackson.databind.json.JsonMapper.builder().build().writeValueAsString(wang);
    assertFalse(json.contains("13900000000"));assertFalse(json.contains("private@example"));assertFalse(json.contains("私人人事"));assertFalse(json.contains("未来岗位"));
    assertEquals(new mailuo.workbench.platform.directory.api.WorkplacePeople.Roster(2,List.of("李明","王臣")),people.roster(new Actor("a")));
  }

  @Test void departmentalHeadcountUsesWorkplaceHomesAndIncludesEmptyDepartments() {
    var duplicate = new Organization("north-market","市场销售部","north");
    var north = new Organization("north","北区",null);
    var hidden = new Organization("hidden","秘密筹备组",null);
    var people = directory(List.of(sales,north,duplicate,hidden));
    var employee = new Actor("a");
    var ambiguous = people.departmentRoster(employee,"市场销售部");
    assertEquals(DepartmentStatus.AMBIGUOUS,ambiguous.status());
    assertEquals(Set.of("市场销售部（sales）","北区/市场销售部"),Set.copyOf(ambiguous.candidates()));
    var visible = people.departmentRoster(employee,"市场销售部（sales）");
    assertEquals(DepartmentStatus.FOUND,visible.status());
    assertEquals("sales",visible.organizationId());
    assertEquals(List.of("李明","王臣"),visible.roster().names());
    assertEquals(0,people.departmentRoster(employee,"秘密筹备组").roster().count());
    assertNull(ambiguous.roster());
    assertEquals(0,people.departmentRoster(reader,"北区/市场销售部").roster().count());
    assertThrows(AccessDenied.class,()->people.departmentRoster(new Actor("left"),"市场销售部"));
  }
  @Test void unknownOrOffboardedCallerAndUnavailableTargetsCannotUseLookup(){
    var people=directory(List.of(sales));
    assertThrows(AccessDenied.class,()->people.list(new Actor("unknown")));assertThrows(AccessDenied.class,()->people.list(new Actor("left")));
    assertThrows(IllegalArgumentException.class,()->people.require(new Actor("a"),"left"));assertThrows(IllegalArgumentException.class,()->people.require(new Actor("a"),"admin"));
    assertThrows(AccessDenied.class,()->people.roster(new Actor("left")));
  }

  @Test void exactDepartmentOverridesAliasAndManagerMustBeExplicitlyAssigned(){
    var marketing=new Organization("marketing","市场营销部",null,null,"b");
    var exact=new Organization("department","市场部",null);
    var people=directory(List.of(marketing,exact));
    assertEquals(ManagerStatus.UNASSIGNED,people.departmentManager(reader,"市场部").status());
    assertEquals(ManagerStatus.NOT_FOUND,people.departmentManager(reader,"人力资源部").status());
    assertEquals(ManagerStatus.UNAVAILABLE,directory(List.of(new Organization("old","技术部",null,null,"left")))
        .departmentManager(reader,"技术部").status());
    var alias=directory(List.of(marketing)).departmentManager(new Actor("a",true),"市场部");
    assertEquals(ManagerStatus.FOUND,alias.status());assertEquals("市场营销部",alias.department());assertEquals("李明",alias.manager());
  }

  @Test void ambiguousDepartmentsReturnReadableQualifiedNamesAndAcceptTheSelection(){
    var north=new Organization("north","北区",null);
    var south=new Organization("south","南区",null);
    var people=directory(List.of(north,south,new Organization("north-market","市场营销部","north",null,"a"),
        new Organization("south-market","市场营销部","south"),new Organization("hidden","市场销售部",null)));
    var ambiguous=people.departmentManager(reader,"市场部");
    assertEquals(ManagerStatus.AMBIGUOUS,ambiguous.status());
    assertEquals(Set.of("北区/市场营销部","南区/市场营销部","市场销售部"),Set.copyOf(ambiguous.candidates()));assertNull(ambiguous.manager());
    assertEquals("王臣",people.departmentManager(reader,"北区/市场营销部").manager());
  }

  @Test void activeEmployeesSeeCrossDepartmentManagersAndOnlyTheirPublicIdentity(){
    var people=directory(List.of(sales,new Organization("other","综合部",null,null,"b"),
        new Organization("lab","实验室",null,null,"b"),new Organization("empty","筹备组",null)));
    var ordinary=new Actor("a");
    assertEquals("王臣",people.departmentManager(ordinary,"市场部").manager());
    assertEquals("李明",people.departmentManager(ordinary,"综合部").manager());
    var person=people.require(ordinary,"b");
    assertEquals("市场销售部",person.organizationName());
    assertEquals(Set.of("综合部","实验室"),Set.copyOf(person.managedDepartments()));
    assertTrue(person.positions().isEmpty());
    assertEquals(ManagerStatus.UNASSIGNED,people.departmentManager(ordinary,"筹备组").status());
    assertThrows(AccessDenied.class,()->people.departmentManager(new Actor("left",false,Set.of("directory.read")),"市场部"));
    for (var id : List.of("admin","left","missing")) {
      var unavailable=directory(List.of(new Organization("x","技术部",null,null,id))).departmentManager(ordinary,"技术部");
      assertEquals(ManagerStatus.UNAVAILABLE,unavailable.status());
      assertNull(unavailable.manager());
    }
  }

  @Test void departmentPathsDisambiguateAcrossTheCompanyForOrdinaryEmployees() {
    var people = directory(List.of(
        new Organization("hidden", "保密上级", null),
        new Organization("market", "市场营销部", "hidden", null, "a"),
        new Organization("hidden-copy", "市场营销部", null),
        new Organization("south", "南区", null),
        new Organization("south-market", "市场销售部", "south")));
    var result = people.departmentManager(reader, "市场部");
    assertEquals(ManagerStatus.AMBIGUOUS, result.status());
    assertEquals(Set.of("南区/市场销售部","市场营销部（hidden-copy）","保密上级/市场营销部"),Set.copyOf(result.candidates()));
    assertEquals(ManagerStatus.AMBIGUOUS,people.departmentManager(reader, "市场营销部").status());
    assertEquals("王臣", people.departmentManager(new Actor("a"), "保密上级/市场营销部").manager());
  }

  @Test
  @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named="MAILUO_DIRECTORY_TEST_MONGO",matches=".+")
  void mongoRosterCountsPeopleAcrossAppointmentsAndKeepsTwoEmployeesWithTheSameName() {
    try(var client=com.mongodb.client.MongoClients.create(System.getenv("MAILUO_DIRECTORY_TEST_MONGO"))) {
      var db=client.getDatabase("mailuo_qa_workplace_"+UUID.randomUUID().toString().replace("-",""));
      try {
        var store=new mailuo.workbench.platform.directory.adapter.out.mongo.MongoDirectory(db);
        var clock=Clock.fixed(now, ZoneOffset.UTC);
        var editor=new DirectoryEditor(store,clock);
        editor.ensureOrganization("sales","市场营销部",null);
        editor.ensurePosition("manager","部门经理","sales");
        editor.ensurePosition("coordinator","协调员","sales");
        editor.ensurePerson("a","同名",profile(EmployeeProfile.EmploymentStatus.ACTIVE));
        editor.ensurePerson("b","同名",profile(EmployeeProfile.EmploymentStatus.ON_LEAVE));
        editor.ensurePerson("c","旧版员工");
        editor.ensurePerson("d","离职交接中");
        store.startOffboarding("d",now);
        editor.ensurePerson("e","已离职",profile(EmployeeProfile.EmploymentStatus.LEFT));
        editor.ensurePerson("admin","受保护账号");
        editor.startAppointment("a","manager",now.minusSeconds(1));
        editor.startAppointment("a","coordinator",now.minusSeconds(1));
        var directory=new WorkplaceDirectory(store,()->Set.of("admin"),clock);
        var roster=directory.roster(new Actor("a"));
        assertEquals(3,roster.count());
        assertEquals(List.of("同名","同名","旧版员工"),roster.names());
        assertEquals(roster.names(),directory.list(new Actor("a")).stream().map(p->p.name()).toList());
        assertEquals(List.of("协调员","部门经理"),directory.require(new Actor("a"),"a").positions());
        var department = directory.departmentRoster(new Actor("a"),"市场营销部");
        assertEquals(DepartmentStatus.FOUND,department.status());
        assertEquals("sales",department.organizationId());
        assertEquals(2,department.roster().count());
        assertEquals(List.of("同名","同名"),department.roster().names());
        assertThrows(AccessDenied.class,()->directory.roster(new Actor("d")));
      } finally {
        db.drop();
      }
    }
  }
}
