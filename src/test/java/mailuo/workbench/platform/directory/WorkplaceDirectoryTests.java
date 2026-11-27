package mailuo.workbench.platform.directory;

import static org.junit.jupiter.api.Assertions.*;
import java.lang.reflect.Proxy;
import java.time.*;
import java.util.*;
import mailuo.workbench.platform.directory.api.DirectoryQuery.*;
import mailuo.workbench.platform.directory.application.*;
import mailuo.workbench.platform.directory.domain.EmployeeProfile;
import mailuo.workbench.platform.directory.port.out.DirectoryAdminStore;
import mailuo.workbench.platform.identity.api.*;
import org.junit.jupiter.api.Test;

class WorkplaceDirectoryTests {
  final Instant now=Instant.parse("2026-11-26T12:00:00Z");
  EmployeeProfile profile(EmployeeProfile.EmploymentStatus status){return new EmployeeProfile("sales",null,status,"13900000000","private@example.test",null,List.of(),List.of(),"私人人事备注");}
  DirectoryAdminStore store(){
    var rows=List.of(
        new DirectoryAdminStore.PersonHistory(new Person("a","王臣"),profile(EmployeeProfile.EmploymentStatus.ACTIVE),List.of(new Appointment("a","sales","manager",now.minusSeconds(1),null),new Appointment("a","sales","future",now.plusSeconds(1),null))),
        new DirectoryAdminStore.PersonHistory(new Person("b","李明"),profile(EmployeeProfile.EmploymentStatus.ACTIVE),List.of()),
        new DirectoryAdminStore.PersonHistory(new Person("left","已离职"),profile(EmployeeProfile.EmploymentStatus.LEFT),List.of()),
        new DirectoryAdminStore.PersonHistory(new Person("admin","系统管理账号"),profile(EmployeeProfile.EmploymentStatus.ACTIVE),List.of()));
    return (DirectoryAdminStore)Proxy.newProxyInstance(getClass().getClassLoader(),new Class[]{DirectoryAdminStore.class},(proxy,method,args)->switch(method.getName()){
      case "findPerson" -> rows.stream().map(DirectoryAdminStore.PersonHistory::person).filter(p->p.id().equals(args[0])).findFirst();
      case "unavailableForWork" -> args[0].equals("left");
      case "allPeopleWithHistory" -> rows;
      case "allOrganizations" -> List.of(new Organization("sales","市场销售部",null));
      case "allPositions" -> List.of(new Position("manager","部门经理","sales",Set.of()),new Position("future","未来岗位","sales",Set.of()));
      default -> throw new UnsupportedOperationException(method.getName());
    });
  }
  @Test void ordinaryEmployeeCanIdentifyCoworkersWithoutReadingPrivateProfiles(){
    var people=new WorkplaceDirectory(store(),()->Set.of("admin"),Clock.fixed(now,ZoneOffset.UTC));
    var rows=people.list(new Actor("a"));assertEquals(2,rows.size());
    var wang=people.require(new Actor("a"),"a");assertEquals("王臣",wang.name());assertEquals("市场销售部",wang.organizationName());assertEquals(List.of("部门经理"),wang.positions());
    String json=tools.jackson.databind.json.JsonMapper.builder().build().writeValueAsString(wang);
    assertFalse(json.contains("13900000000"));assertFalse(json.contains("private@example"));assertFalse(json.contains("私人人事"));assertFalse(json.contains("未来岗位"));
  }
  @Test void unknownOrOffboardedCallerAndUnavailableTargetsCannotUseLookup(){
    var people=new WorkplaceDirectory(store(),()->Set.of("admin"),Clock.fixed(now,ZoneOffset.UTC));
    assertThrows(AccessDenied.class,()->people.list(new Actor("unknown")));assertThrows(AccessDenied.class,()->people.list(new Actor("left")));
    assertThrows(IllegalArgumentException.class,()->people.require(new Actor("a"),"left"));assertThrows(IllegalArgumentException.class,()->people.require(new Actor("a"),"admin"));
  }
}
