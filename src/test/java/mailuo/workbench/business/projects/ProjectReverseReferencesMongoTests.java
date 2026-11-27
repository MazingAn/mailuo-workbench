package mailuo.workbench.business.projects;

import static org.junit.jupiter.api.Assertions.*;
import com.mongodb.client.MongoClients;
import java.time.*;
import java.util.*;
import mailuo.workbench.business.projects.adapter.out.mongo.MongoProjects;
import mailuo.workbench.business.projects.api.ProjectFile.*;
import mailuo.workbench.business.projects.application.Projects;
import mailuo.workbench.platform.identity.api.*;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import tools.jackson.databind.json.JsonMapper;

class ProjectReverseReferencesMongoTests {
  private final Instant now=Instant.parse("2026-11-26T12:00:00Z");
  private Project project(String id,String organization,String customer,List<ContractLink> contracts) {
    var template=new Template("general",1,"通用",null,List.of(),List.of("启动"),List.of());
    var input=new Input(1,id,organization,"owner",customer,"general",1,Status.ACTIVE,Map.of(),Map.of(),List.of());
    return new Project(id,1,input,template,contracts,"owner",now,now);
  }
  @Test @EnabledIfEnvironmentVariable(named="MAILUO_DIRECTORY_TEST_MONGO",matches=".+")
  void indexedReverseLinksBackfillLegacyDataAndRecheckCurrentProjectScope() {
    try(var client=MongoClients.create(System.getenv("MAILUO_DIRECTORY_TEST_MONGO"))) {
      var database=client.getDatabase("mailuo_qa_project_links_"+UUID.randomUUID().toString().replace("-",""));
      try {
        var json=JsonMapper.builder().build();var store=new MongoProjects(database,json);
        var link=new ContractLink("contract",2,"主合同",null,"owner",now);
        assertTrue(store.insert(project("visible","sales","customer",List.of(link))));
        assertTrue(store.insert(project("hidden","other","customer",List.of(link))));
        assertTrue(store.insert(project("unrelated","sales","another-customer",List.of())));
        assertEquals(2,store.related("customer",null,0,10).size());
        assertEquals(2,store.related(null,"contract",0,10).size());
        assertTrue(store.related("another-customer","contract",0,10).isEmpty());
        var allowed=new HashSet<>(Set.of("sales"));
        var access=new ResourceAccess(){
          public boolean permits(Actor actor,String action,String organization,String person){return allowed.contains(organization);}
          public void require(Actor actor,String action,String organization,String person){if(!permits(actor,action,organization,person))throw new AccessDenied();}
        };
        var projects=new Projects(store,null,access,null,null,null,Clock.systemUTC());
        assertEquals(List.of("visible"),projects.relatedIds(new Actor("owner"),"customer",null,3));
        allowed.clear();assertTrue(projects.relatedIds(new Actor("owner"),null,"contract",3).isEmpty());
        database.getCollection("projects").updateOne(new Document("_id","visible"),new Document("$unset",new Document("customerId","").append("contractIds","")));
        var rebuilt=new MongoProjects(database,json);
        assertEquals(2,rebuilt.related(null,"contract",0,10).size());
        assertEquals(1,rebuilt.find("visible").orElseThrow().version());
        var revised=project("visible","sales","another-customer",List.of());
        assertTrue(rebuilt.replace(new Project(revised.id(),2,revised.information(),revised.template(),revised.contracts(),revised.createdBy(),now,now),1));
        assertEquals(List.of("hidden"),rebuilt.related(null,"contract",0,10).stream().map(Project::id).toList());
      } finally {database.drop();}
    }
  }
}
